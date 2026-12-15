package org.libprunus.core.plugin.aot.task

import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.ABSTRACT_LOG_CONFIG_FQCN
import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.ABSTRACT_LOG_CONFIG_SERVICE_PATH
import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.GENERATED_AOT_PACKAGE
import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.MODULE_DESCRIPTOR_PATH
import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.WHITELIST_RESOURCE_PATH

import java.io.UncheckedIOException
import java.security.MessageDigest
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.tasks.bundling.Jar
import org.gradle.testfixtures.ProjectBuilder
import org.libprunus.core.plugin.aot.AotConfigurer
import org.libprunus.core.plugin.aot.AotExtension
import org.libprunus.core.plugin.aot.AotMode
import org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants
import org.libprunus.core.plugin.aot.fixture.PackagedModuleFixture
import org.libprunus.core.plugin.buildlogic.JavaBuildExtension
import spock.lang.Specification
import spock.lang.TempDir

class VerifyPackagedLibraryWhitelistTaskSpec extends Specification {

    private static final String VERIFIER_TASK = 'verifyPackagedLibraryWhitelist'
    private static final String GENERATED_PATH = GENERATED_AOT_PACKAGE.replace('.', '/')
    private static final String GENERATED_CLASS = "${GENERATED_PATH}/nested/Binding.class"
    private static final String SIBLING_PREFIX_CLASS = "${GENERATED_PATH}extra/Marker.class"

    @TempDir
    File projectDirectory

    def "library check depends on the verifier wired to the configured module JAR"() {
        given:
        def project = configuredProject(AotMode.LIBRARY)
        def check = project.tasks.getByName('check')
        def jar = project.tasks.named('jar', Jar).get()
        def archive = jar.archiveFile.get().asFile

        when:
        def verifier = requireVerifier(project)
        def checkDependencies = check.taskDependencies.getDependencies(check)*.path

        then:
        verifyAll {
            verifier.path in checkDependencies
            jar.path !in checkDependencies
            verifier.inputs.files.files == [archive, verifier.generatedWhitelist.get().asFile] as Set
            verifier.taskDependencies.getDependencies(verifier)*.path as Set ==
                    [jar.path, project.tasks.getByName(PrunusPluginConstants.GENERATE_LIBRARY_WHITELIST_TASK).path] as Set
            verifier.outputs.files.files.empty
        }
    }

    def "library verifier accepts an empty whitelist file with #permittedEntries"() {
        given:
        def project = configuredProject(AotMode.LIBRARY)
        def verifier = requireVerifier(project)
        def archive = project.tasks.named('jar', Jar).get().archiveFile.get().asFile
        writeJar(archive, [WHITELIST_RESOURCE_PATH, 'sample/Registry.class',
            SIBLING_PREFIX_CLASS, "${GENERATED_PATH}/notice.txt"] + extraEntries)

        when:
        verifyArchive(verifier)

        then:
        noExceptionThrown()

        where:
        permittedEntries                  | extraEntries
        'ordinary entries'                | []
        'a directory at the service path' | [ABSTRACT_LOG_CONFIG_SERVICE_PATH + '/']
    }

    def "library verifier accepts a named module without a logging provider"() {
        given:
        def project = configuredProject(AotMode.LIBRARY)
        def verifier = requireVerifier(project)
        def archive = project.tasks.named('jar', Jar).get().archiveFile.get().asFile
        def descriptor = PackagedModuleFixture.descriptor('sample.library', ['sample.OtherService': ['sample.OtherProvider']])
        writeJar(archive, [WHITELIST_RESOURCE_PATH, 'sample/OtherProvider.class'], '', [(MODULE_DESCRIPTOR_PATH): descriptor])

        when:
        verifyArchive(verifier)

        then:
        noExceptionThrown()
    }

    def "application check has direct dependencies and excludes the library verifier and module JAR"() {
        given:
        def project = configuredProject(AotMode.APPLICATION)
        def check = project.tasks.getByName('check')

        when:
        def dependencies = check.taskDependencies.getDependencies(check)*.path

        then:
        !dependencies.empty
        ":${VERIFIER_TASK}".toString() !in dependencies
        ':jar' !in dependencies
    }

    def "library verifier onlyIf rejects application mode"() {
        given:
        def verifier = requireVerifier(configuredProject(AotMode.APPLICATION))

        when:
        def shouldRun = verifier.onlyIf.isSatisfiedBy(verifier)

        then:
        !shouldRun
    }

    def "library verifier refuses #defect and names the configured archive and entry"() {
        given:
        def project = configuredProject(AotMode.LIBRARY)
        def verifier = requireVerifier(project)
        def archive = project.tasks.named('jar', Jar).get().archiveFile.get().asFile
        writeJar(archive, entries)
        def original = archiveDigest(archive)

        when:
        verifyArchive(verifier)

        then:
        def failure = thrown(GradleException)
        verifyAll {
            failure.message.contains(archive.name)
            failure.message.contains(rejectedEntry)
            archiveDigest(archive) == original
        }

        where:
        defect                           | entries                                                         || rejectedEntry
        'an empty JAR'                   | []                                                              || WHITELIST_RESOURCE_PATH
        'a whitelist directory'          | [WHITELIST_RESOURCE_PATH + '/']                                  || WHITELIST_RESOURCE_PATH
        'a logging service entry'        | [WHITELIST_RESOURCE_PATH, ABSTRACT_LOG_CONFIG_SERVICE_PATH]       || ABSTRACT_LOG_CONFIG_SERVICE_PATH
        'a nested generated class'       | [WHITELIST_RESOURCE_PATH, GENERATED_CLASS]                        || GENERATED_CLASS
    }

    def "library verifier refuses a descriptor that declares a logging provider"() {
        given:
        def project = configuredProject(AotMode.LIBRARY)
        def verifier = requireVerifier(project)
        def archive = project.tasks.named('jar', Jar).get().archiveFile.get().asFile
        def descriptor = PackagedModuleFixture.descriptor('sample.library', [(ABSTRACT_LOG_CONFIG_FQCN): ['sample.Binding']])
        writeJar(archive, [WHITELIST_RESOURCE_PATH, 'sample/Binding.class'], '', [(MODULE_DESCRIPTOR_PATH): descriptor])
        def original = archiveDigest(archive)

        when:
        verifyArchive(verifier)

        then:
        def failure = thrown(GradleException)
        verifyAll {
            failure.message.contains(archive.name)
            failure.message.contains(ABSTRACT_LOG_CONFIG_FQCN)
            failure.message.contains(MODULE_DESCRIPTOR_PATH)
            archiveDigest(archive) == original
        }
    }

    def "library verifier reports a corrupt archive by name"() {
        given:
        def project = configuredProject(AotMode.LIBRARY)
        def verifier = requireVerifier(project)
        def archive = project.tasks.named('jar', Jar).get().archiveFile.get().asFile
        archive.parentFile.mkdirs()
        archive.text = 'invalid archive bytes'
        def original = archiveDigest(archive)

        when:
        verifyArchive(verifier)

        then:
        def failure = thrown(UncheckedIOException)
        verifyAll {
            failure.message.contains(archive.name)
            archiveDigest(archive) == original
        }
    }

    def "library verifier reads a replacement JAR at the same path"() {
        given:
        def project = configuredProject(AotMode.LIBRARY)
        def verifier = requireVerifier(project)
        def archive = project.tasks.named('jar', Jar).get().archiveFile.get().asFile
        writeJar(archive, [WHITELIST_RESOURCE_PATH])
        verifyArchive(verifier)
        writeJar(archive, [WHITELIST_RESOURCE_PATH, ABSTRACT_LOG_CONFIG_SERVICE_PATH])
        def replacement = archiveDigest(archive)

        when:
        verifyArchive(verifier)

        then:
        def failure = thrown(GradleException)
        verifyAll {
            failure.message.contains(archive.name)
            failure.message.contains(ABSTRACT_LOG_CONFIG_SERVICE_PATH)
            archiveDigest(archive) == replacement
        }
    }

    def "library verifier resolves whitelist classes from the packaged library, platform and selected dependencies"() {
        given:
        def project = configuredProject(AotMode.LIBRARY)
        def verifier = requireVerifier(project)
        def archive = project.tasks.named('jar', Jar).get().archiveFile.get().asFile
        def dependency = new File(projectDirectory, 'dependency.jar')
        writeJar(dependency, ['sample/External.class'])
        verifier.runtimeClasspath.from(dependency)
        def whitelist = 'java.lang.String\nsample.Registry\nsample.External'
        def generated = verifier.generatedWhitelist.get().asFile
        generated.parentFile.mkdirs()
        generated.setText(whitelist, 'UTF-8')
        writeJar(archive, [WHITELIST_RESOURCE_PATH, 'sample/Registry.class'], whitelist)

        when:
        verifyArchive(verifier)

        then:
        noExceptionThrown()
    }

    def "library verifier rejects a whitelist entry whose class is missing from the selected dependencies"() {
        given:
        def project = configuredProject(AotMode.LIBRARY)
        def verifier = requireVerifier(project)
        def archive = project.tasks.named('jar', Jar).get().archiveFile.get().asFile
        writeJar(archive, [WHITELIST_RESOURCE_PATH], 'sample.External')

        when:
        verifyArchive(verifier)

        then:
        def failure = thrown(GradleException)
        failure.message.contains('sample/External.class')
    }

    private Project configuredProject(AotMode mode) {
        def project = ProjectBuilder.builder().withProjectDir(projectDirectory).build()
        project.pluginManager.apply('java-library')
        def javaBuild = project.objects.newInstance(JavaBuildExtension)
        def aot = project.objects.newInstance(AotExtension)
        new AotConfigurer(project, aot, javaBuild).apply()
        aot.enabled.set(true)
        aot.mode.set(mode)
        aot.logRegistryClass.set('sample.Registry')
        project.tasks.named('jar', Jar).configure { archiveFileName.set('custom-library.jar') }
        project.evaluate()
        project
    }

    private static Task requireVerifier(Project project) {
        def verifier = project.tasks.findByName(VERIFIER_TASK)
        assert verifier != null : "Expected library task ${VERIFIER_TASK} in ${project.path}"
        verifier
    }

    private static void verifyArchive(Task verifier) {
        // ProjectBuilder does not run tasks. TestKit exercises the scheduled verifier through check.
        def generated = verifier.generatedWhitelist.get().asFile
        if (!generated.exists()) {
            generated.parentFile.mkdirs()
            generated.createNewFile()
        }
        assert !verifier.actions.empty
        verifier.actions.each { it.execute(verifier) }
    }

    private static String archiveDigest(File archive) {
        MessageDigest.getInstance('SHA-256').digest(archive.bytes).encodeHex().toString()
    }

    private static void writeJar(
            File archive, List<String> entries, String whitelist = '', Map<String, byte[]> binaryEntries = [:]) {
        archive.parentFile.mkdirs()
        new JarOutputStream(archive.newOutputStream()).withCloseable { output ->
            entries.each { path ->
                output.putNextEntry(new JarEntry(path))
                if (path == WHITELIST_RESOURCE_PATH) {
                    output.write(whitelist.getBytes('UTF-8'))
                }
                output.closeEntry()
            }
            binaryEntries.each { path, bytes ->
                output.putNextEntry(new JarEntry(path))
                output.write(bytes)
                output.closeEntry()
            }
        }
    }
}
