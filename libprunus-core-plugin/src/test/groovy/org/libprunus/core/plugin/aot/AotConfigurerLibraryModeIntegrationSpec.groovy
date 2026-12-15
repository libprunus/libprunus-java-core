package org.libprunus.core.plugin.aot

import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.ABSTRACT_LOG_CONFIG_SERVICE_PATH
import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.GENERATED_AOT_BINDING_DIR
import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.GENERATED_AOT_PACKAGE
import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.GENERATE_AOT_BINDING_TASK
import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.GENERATE_LIBRARY_WHITELIST_TASK
import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.WHITELIST_RESOURCE_PATH
import static org.libprunus.core.plugin.aot.fixture.OfflineFixtureRepo.PLUGIN_ID
import static org.libprunus.core.plugin.aot.fixture.OfflineFixtureRepo.PUBLICATION_VERSION
import static org.libprunus.core.plugin.aot.fixture.SiblingClasspathProbe.readEntry

import java.util.jar.JarFile
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.gradle.util.GradleVersion
import org.libprunus.core.plugin.aot.fixture.IntegrationTestRepo
import org.libprunus.core.plugin.aot.fixture.OfflineFixtureRepo
import org.libprunus.core.plugin.aot.fixture.TestKitDaemon
import spock.lang.Specification
import spock.lang.TempDir

class AotConfigurerLibraryModeIntegrationSpec extends Specification {

    private static final String PROJECT_NAME = 'library-mode-switch'
    private static final String ARCHIVE_PATH = "build/libs/${PROJECT_NAME}.jar"
    private static final String REGISTRY = 'sample.Registry'
    private static final String REGISTRY_CLASS = REGISTRY.replace('.', '/') + '.class'
    private static final String GENERATED_PREFIX = GENERATED_AOT_PACKAGE.replace('.', '/') + '/'
    private static final String VERIFIER_TASK = ':verifyPackagedLibraryWhitelist'
    private static final String JAR_TASK = ':jar'
    private static final String CHECK_TASK = ':check'
    private static final String GENERATE_BINDING = ":${GENERATE_AOT_BINDING_TASK}"
    private static final String GENERATE_WHITELIST = ":${GENERATE_LIBRARY_WHITELIST_TASK}"
    private static final String REPORT_TASK = 'reportMainOutput'
    private static final String MEMBERSHIP_PREFIX = 'Main output contains application binding directory: '
    private static final String CACHE_ENTRY_PREFIX = 'Configuration cache entry '
    private static final String CACHE_STORED = 'Configuration cache entry stored.'
    private static final String CACHE_REUSING = 'Reusing configuration cache.'
    private static final String CACHE_REUSED = 'Configuration cache entry reused.'

    @TempDir
    File projectDirectory

    @TempDir
    File testKitDirectory

    def "library check excludes existing application output and verifies the JAR again on cache reuse"() {
        given:
        writeProject()
        def directory = new File(projectDirectory, "build/${GENERATED_AOT_BINDING_DIR}")
        def archive = new File(projectDirectory, ARCHIVE_PATH)
        def application = buildRunner(AotMode.APPLICATION, 'jar', REPORT_TASK).build()
        assert application.task(GENERATE_BINDING)?.outcome == TaskOutcome.SUCCESS
        assert application.task(JAR_TASK)?.outcome == TaskOutcome.SUCCESS
        assert membershipLines(application) == ["${MEMBERSHIP_PREFIX}true".toString()]
        assert directory.isDirectory()
        def bindingClass = new JarFile(archive).withCloseable { jar ->
            def bindingName = new String(readEntry(jar, ABSTRACT_LOG_CONFIG_SERVICE_PATH), 'UTF-8').trim()
            def classPath = bindingName.replace('.', '/') + '.class'
            assert classPath.startsWith(GENERATED_PREFIX)
            assert jar.getJarEntry(classPath) != null
            classPath
        }
        def staleBinding = new File(directory, bindingClass)
        def staleService = new File(directory, ABSTRACT_LOG_CONFIG_SERVICE_PATH)
        assert staleBinding.isFile()
        assert staleService.isFile()
        String[] libraryTasks = ['check', REPORT_TASK, '-x', 'test', '-x', 'jacocoTestCoverageVerification']

        when:
        def runner = buildRunner(AotMode.LIBRARY, libraryTasks)
        def library = runner.build()
        def libraryEntries = new JarFile(archive).withCloseable { jar ->
            jar.entries().toList()*.name
        }
        def replay = runner.build()

        then:
        verifyAll {
            staleBinding.isFile()
            staleService.isFile()
            membershipLines(library) == ["${MEMBERSHIP_PREFIX}false".toString()]
            library.task(GENERATE_BINDING)?.outcome == TaskOutcome.SKIPPED
            library.task(GENERATE_WHITELIST)?.outcome == TaskOutcome.SUCCESS
            library.task(JAR_TASK)?.outcome == TaskOutcome.SUCCESS
            library.task(VERIFIER_TASK)?.outcome == TaskOutcome.SUCCESS
            library.task(CHECK_TASK)?.outcome == TaskOutcome.SUCCESS
            WHITELIST_RESOURCE_PATH in libraryEntries
            REGISTRY_CLASS in libraryEntries
            ABSTRACT_LOG_CONFIG_SERVICE_PATH !in libraryEntries
            libraryEntries.findAll { it.startsWith(GENERATED_PREFIX) && it.endsWith('.class') }.empty
            cacheLines(library) == [CACHE_STORED]
            cacheLines(replay) == [CACHE_REUSING, CACHE_REUSED]
            replay.task(JAR_TASK)?.outcome == TaskOutcome.UP_TO_DATE
            replay.task(VERIFIER_TASK)?.outcome == TaskOutcome.SUCCESS
            replay.task(CHECK_TASK)?.outcome == TaskOutcome.SUCCESS
        }
    }

    def "library check passes with the whitelist and fails through the verifier when the JAR omits it"() {
        given:
        writeProject()
        def archive = new File(projectDirectory, ARCHIVE_PATH)
        def runner = buildRunner(AotMode.LIBRARY, CHECK_TASK, '-x', 'test', '-x', 'jacocoTestCoverageVerification')
        def valid = runner.build()
        def validContainsWhitelist = containsWhitelist(archive)
        def expectedRefusal = "Library JAR ${archive.absolutePath} is missing ${WHITELIST_RESOURCE_PATH}"
        new File(projectDirectory, 'build.gradle').append("""
tasks.named('jar', Jar) {
    exclude('${WHITELIST_RESOURCE_PATH}')
}
""", 'UTF-8')

        when:
        def refused = runner.buildAndFail()
        def refusedContainsWhitelist = containsWhitelist(archive)

        then:
        verifyAll {
            validContainsWhitelist
            valid.task(VERIFIER_TASK)?.outcome == TaskOutcome.SUCCESS
            valid.task(CHECK_TASK)?.outcome == TaskOutcome.SUCCESS
            !refusedContainsWhitelist
            refused.task(JAR_TASK)?.outcome == TaskOutcome.SUCCESS
            refused.task(VERIFIER_TASK)?.outcome == TaskOutcome.FAILED
            refused.task(CHECK_TASK) == null
            refused.output.contains(expectedRefusal)
        }
    }

    def cleanup() {
        TestKitDaemon.stop(testKitDirectory)
    }

    private GradleRunner buildRunner(AotMode mode, String... tasks) {
        GradleRunner.create()
                .withProjectDir(projectDirectory)
                .withTestKitDir(testKitDirectory)
                .withDebug(false)
                .withArguments(['--offline', '--configuration-cache', '--no-build-cache', '--console=plain',
                    "-PaotMode=${mode.name()}".toString()] + tasks.toList())
    }

    private static boolean containsWhitelist(File archive) {
        new JarFile(archive).withCloseable { it.getJarEntry(WHITELIST_RESOURCE_PATH) != null }
    }

    private static List<String> membershipLines(BuildResult result) {
        result.output.readLines().findAll { it.startsWith(MEMBERSHIP_PREFIX) }
    }

    private static List<String> cacheLines(BuildResult result) {
        result.output.readLines().findAll {
            it.startsWith(CACHE_ENTRY_PREFIX) || it.startsWith(CACHE_REUSING)
        }
    }

    private void writeProject() {
        new File(projectDirectory, 'settings.gradle').text = "rootProject.name = '${PROJECT_NAME}'\n"
        OfflineFixtureRepo.publishPlugin(projectDirectory, GradleRunner.create().withPluginClasspath().pluginClasspath)
        new File(projectDirectory, 'build.gradle').text = """
plugins {
    id '${PLUGIN_ID}' version '${PUBLICATION_VERSION}'
    id 'java-library'
}

import org.libprunus.core.plugin.aot.AotMode

assert gradle.gradleVersion == '${GradleVersion.current().version}'

repositories {
${IntegrationTestRepo.repositoryBlock(4)}
${OfflineFixtureRepo.repositoryBlock(4)}
}

dependencies {
    implementation 'org.libprunus:libprunus-core:${IntegrationTestRepo.CORE_VERSION}'
}

prunus.javaBuild {
    pitestCheckEnabled = false
}

prunus.aot {
    enabled = true
    mode.set(providers.gradleProperty('aotMode').map { AotMode.valueOf(it) })
    logRegistryClass = '${REGISTRY}'
}

configurations.errorprone.dependencies.clear()
tasks.withType(JavaCompile).configureEach { options.errorprone.enabled = false }
spotless.enforceCheck = false

abstract class ReportMainOutput extends DefaultTask {
    @InputFiles
    abstract ConfigurableFileCollection getMainOutput()

    @Internal
    abstract DirectoryProperty getBindingDirectory()

    @TaskAction
    void report() {
        logger.lifecycle('${MEMBERSHIP_PREFIX}' + mainOutput.files.contains(bindingDirectory.get().asFile))
    }
}

tasks.register('${REPORT_TASK}', ReportMainOutput) {
    mainOutput.from(sourceSets.main.output)
    bindingDirectory.set(layout.buildDirectory.dir('${GENERATED_AOT_BINDING_DIR}'))
}
"""
        def registrySource = new File(projectDirectory, 'src/main/java/sample/Registry.java')
        registrySource.parentFile.mkdirs()
        registrySource.text = '''
package sample;

import org.libprunus.core.log.annotation.LogRegistry;

@LogRegistry
public final class Registry {}
'''
    }
}
