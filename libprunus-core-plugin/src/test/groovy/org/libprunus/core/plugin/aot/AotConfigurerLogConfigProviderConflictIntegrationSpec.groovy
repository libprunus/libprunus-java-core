package org.libprunus.core.plugin.aot

import java.nio.file.Files
import java.util.jar.JarFile
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants
import org.libprunus.core.plugin.aot.fixture.ApplicationBindingFixture
import org.libprunus.core.plugin.aot.fixture.OfflineFixtureRepo
import org.libprunus.core.plugin.aot.fixture.TestKitDaemon
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir

class AotConfigurerLogConfigProviderConflictIntegrationSpec extends Specification {

    private static final String SCAN_TASK = ':consumer:resolveLogConfigProviderConflict'
    private static final String PROVIDER_JAR_TASK = ':provider:jar'
    private static final String CONSUMER_JAR_TASK = ':consumer:jar'
    private static final String PROVIDER_COMPILE_TASK = ':provider:compileJava'
    private static final String PROVIDER_RESOURCES_TASK = ':provider:processResources'
    private static final String PROVIDER_JAR_PATH = 'provider/build/libs/provider.jar'
    private static final String CONSUMER_JAR_PATH = 'consumer/build/libs/consumer.jar'
    private static final String PROVIDER_BINDING = 'sample.ProviderBinding'
    private static final String BINDING_CLASS_PATH = PROVIDER_BINDING.replace('.', '/') + '.class'
    private static final String DESCRIPTOR_PATH = PrunusPluginConstants.ABSTRACT_LOG_CONFIG_SERVICE_PATH
    private static final String SOURCE_DESCRIPTOR_PATH = "provider/src/main/resources/${DESCRIPTOR_PATH}"
    private static final String PROVIDER_DESCRIPTOR_PATH = "provider/build/resources/main/${DESCRIPTOR_PATH}"
    private static final String PROVIDER_BINDING_PATH = "provider/build/classes/java/main/${BINDING_CLASS_PATH}"
    private static final String CONSUMER_BINDING_PATH = "consumer/build/classes/java/main/${BINDING_CLASS_PATH}"
    private static final String BINDING_CLASS_ARGUMENT =
            "-P${PrunusPluginConstants.AOT_PROVIDER_BINDING_CLASS_PROPERTY}=${PROVIDER_BINDING}"
    private static final String SCAN_DIAGNOSTIC_PREFIX = 'Provider conflict check: '
    private static final String SCAN_DIAGNOSTIC =
            "${SCAN_DIAGNOSTIC_PREFIX}selectedBindingClass=${PROVIDER_BINDING}, explicitOverride=true, classpathEntries="
    private static final String CACHE_ENTRY_PREFIX = 'Configuration cache entry '

    @Shared
    @TempDir
    File testProjectDir

    @Shared
    @TempDir
    File cacheTestKitDir

    def "application-mode siblings with mutual runtime dependencies both build their JARs"() {
        given:
        File consumerDir = writeProject(testProjectDir)
        new File(testProjectDir, 'provider/build.gradle').text = new File(consumerDir, 'build.gradle')
                .text.replace("project(':provider')", "project(':consumer')") + '\nsourceSets.main.java.setSrcDirs([])\n'

        when:
        def result = embeddedRunner(CONSUMER_JAR_TASK, PROVIDER_JAR_TASK).build()

        then:
        verifyAll {
            result.task(CONSUMER_JAR_TASK)?.outcome == TaskOutcome.SUCCESS
            result.task(PROVIDER_JAR_TASK)?.outcome == TaskOutcome.SUCCESS
        }
    }

    def "standalone provider scan finds the binding in sibling class and resource directories"() {
        given:
        writeProject(testProjectDir)
        writeProviderDescriptor(testProjectDir)

        when:
        def result = embeddedRunner(SCAN_TASK, BINDING_CLASS_ARGUMENT).build()

        then:
        verifyDirectoryScan(result, testProjectDir)
        verifyAll {
            result.task(':consumer:classes') == null
            result.task(CONSUMER_JAR_TASK) == null
        }
    }

    def "standalone provider scan excludes the consumer's existing JAR and classes"() {
        given:
        File consumerDir = writeProject(testProjectDir)
        embeddedRunner(PROVIDER_JAR_TASK).build()
        def providerJar = new File(testProjectDir, PROVIDER_JAR_PATH)
        def consumerJar = new File(testProjectDir, CONSUMER_JAR_PATH)
        consumerJar.parentFile.mkdirs()
        Files.copy(providerJar.toPath(), consumerJar.toPath())
        def consumerClass = new File(testProjectDir, CONSUMER_BINDING_PATH)
        consumerClass.parentFile.mkdirs()
        new JarFile(providerJar).withCloseable { jar ->
            jar.getInputStream(jar.getJarEntry(BINDING_CLASS_PATH)).withCloseable { binding ->
                Files.copy(binding, consumerClass.toPath())
            }
        }
        new File(consumerDir, 'build.gradle').append('''
dependencies {
    runtimeOnly files(sourceSets.main.output.classesDirs.files)
}
''')

        when:
        def result = embeddedRunner(SCAN_TASK, BINDING_CLASS_ARGUMENT).build()
        def diagnostic = outputLine(result, SCAN_DIAGNOSTIC_PREFIX)

        then:
        verifyAll {
            result.task(SCAN_TASK)?.outcome == TaskOutcome.SUCCESS
            diagnostic == "${SCAN_DIAGNOSTIC}1"
            result.task(':consumer:classes') == null
            result.task(CONSUMER_JAR_TASK) == null
        }
    }

    def "provider scan reads sibling directories before packaging the consumer in the same invocation"() {
        given:
        writeProject(testProjectDir)
        writeProviderDescriptor(testProjectDir)

        when:
        def result = embeddedRunner(SCAN_TASK, CONSUMER_JAR_TASK, BINDING_CLASS_ARGUMENT)
                .build()

        then:
        verifyDirectoryScan(result, testProjectDir)
        verifyAll {
            result.task(CONSUMER_JAR_TASK)?.outcome == TaskOutcome.SUCCESS
            result.tasks.indexOf(result.task(SCAN_TASK)) < result.tasks.indexOf(result.task(CONSUMER_JAR_TASK))
            new File(testProjectDir, CONSUMER_JAR_PATH).isFile()
        }
    }

    def "application check generates and verifies the same packaged provider binding with #selection"() {
        given:
        def projectDir = new File(testProjectDir, "application-${selection}")
        def fixture = new ApplicationBindingFixture(projectDir)
        def bindingId = fixture.bindingId()
        def binding = override ?: [PrunusPluginConstants.GENERATED_AOT_PACKAGE, bindingId,
            PrunusPluginConstants.GENERATED_AOT_BINDING_IMPL_SIMPLE_NAME].join('.')
        def bindingEntry = binding.replace('.', '/') + '.class'
        def archive = fixture.archive()
        def generatedDescriptor = new File(projectDir, "build/${PrunusPluginConstants.GENERATED_AOT_BINDING_DIR}${DESCRIPTOR_PATH}")
        def prefix = 'Packaged provider binding verified: '
        def verification = "${prefix}archive=${archive.absolutePath}, bindingId=${bindingId}, selectedBinding=${binding}, explicitOverride=${!override.empty}, spiProvider=${binding}".toString()

        when:
        def result = fixture.runner(override).build()

        then:
        verifyAll {
            result.task(":${PrunusPluginConstants.GENERATE_AOT_BINDING_TASK}")?.outcome == TaskOutcome.SUCCESS
            result.task(':bootJar')?.outcome == TaskOutcome.SUCCESS
            result.task(":${PrunusPluginConstants.VERIFY_BOOT_JAR_PROVIDER_BINDING_TASK}")?.outcome == TaskOutcome.SUCCESS
            result.task(':check')?.outcome == TaskOutcome.SUCCESS
            generatedDescriptor.readLines('UTF-8') == [binding]
            new JarFile(archive).withCloseable { it.getJarEntry("BOOT-INF/classes/${bindingEntry}") != null }
            new JarFile(archive).withCloseable { jar ->
                jar.getInputStream(jar.getJarEntry("BOOT-INF/classes/${DESCRIPTOR_PATH}")).withCloseable {
                    it.readLines('UTF-8')
                }
            } == [binding]
            result.output.readLines().findAll { it.startsWith(prefix) } == [verification]
        }

        where:
        selection          | override
        'default binding'  | ''
        'explicit binding' | ApplicationBindingFixture.EXPLICIT_BINDING
    }

    def "a standalone scan through the versioned plugin stores the configuration cache entry"() {
        given:
        def projectDir = new File(testProjectDir, 'store-configuration-cache')
        def runner = configurationCacheRunner(projectDir)

        when:
        def result = runner.build()
        def entryLine = outputLine(result, CACHE_ENTRY_PREFIX)

        then:
        verifyDirectoryScan(result, projectDir)
        entryLine == 'Configuration cache entry stored.'
        result.task(CONSUMER_JAR_TASK) == null
    }

    def "a standalone scan through the versioned plugin reuses the configuration cache entry and restores provider outputs"() {
        given:
        def projectDir = new File(testProjectDir, 'reuse-configuration-cache')
        def runner = configurationCacheRunner(projectDir)
        runner.build()
        Files.delete(new File(projectDir, PROVIDER_BINDING_PATH).toPath())
        Files.delete(new File(projectDir, PROVIDER_DESCRIPTOR_PATH).toPath())

        when:
        def replay = runner.build()
        def reuseLine = outputLine(replay, 'Reusing configuration cache')
        def entryLine = outputLine(replay, CACHE_ENTRY_PREFIX)

        then:
        verifyDirectoryScan(replay, projectDir)
        verifyAll {
            reuseLine == 'Reusing configuration cache.'
            entryLine == 'Configuration cache entry reused.'
            replay.task(PROVIDER_COMPILE_TASK)?.outcome == TaskOutcome.SUCCESS
            replay.task(PROVIDER_RESOURCES_TASK)?.outcome == TaskOutcome.SUCCESS
            replay.task(CONSUMER_JAR_TASK) == null
            TestKitDaemon.pids(cacheTestKitDir).size() == 1
        }
    }

    def cleanup() {
        [PROVIDER_JAR_PATH, CONSUMER_JAR_PATH, CONSUMER_BINDING_PATH, SOURCE_DESCRIPTOR_PATH, PROVIDER_DESCRIPTOR_PATH].each { path ->
            Files.deleteIfExists(new File(testProjectDir, path).toPath())
        }
    }

    def cleanupSpec() {
        TestKitDaemon.stop(cacheTestKitDir)
    }

    private static void verifyDirectoryScan(BuildResult result, File projectDir) {
        assert result.task(SCAN_TASK)?.outcome == TaskOutcome.SUCCESS
        def tasks = result.tasks*.path
        [PROVIDER_COMPILE_TASK, PROVIDER_RESOURCES_TASK].each { producer ->
            assert result.task(producer)?.outcome in [TaskOutcome.SUCCESS, TaskOutcome.UP_TO_DATE]
            assert tasks.indexOf(producer) < tasks.indexOf(SCAN_TASK)
        }
        assert new File(projectDir, PROVIDER_BINDING_PATH).isFile()
        assert new File(projectDir, PROVIDER_DESCRIPTOR_PATH).readLines('UTF-8') == [PROVIDER_BINDING]
        def diagnostic = outputLine(result, SCAN_DIAGNOSTIC_PREFIX)
        assert diagnostic == "${SCAN_DIAGNOSTIC}2"
        assert result.task(PROVIDER_JAR_TASK) == null
        assert !new File(projectDir, PROVIDER_JAR_PATH).exists()
    }

    private static String outputLine(BuildResult result, String prefix) {
        result.output.readLines().find { it.startsWith(prefix) }?.stripTrailing()
    }

    private static void writeProviderDescriptor(File projectDir) {
        def descriptor = new File(projectDir, SOURCE_DESCRIPTOR_PATH)
        descriptor.parentFile.mkdirs()
        descriptor.setText("${PROVIDER_BINDING}\n", 'UTF-8')
    }

    private GradleRunner configurationCacheRunner(File projectDir) {
        writeProject(projectDir, "id '${OfflineFixtureRepo.PLUGIN_ID}' version '${OfflineFixtureRepo.PUBLICATION_VERSION}'")
        writeProviderDescriptor(projectDir)
        OfflineFixtureRepo.publishPlugin(projectDir, GradleRunner.create().withPluginClasspath().pluginClasspath)
        // Gradle rejects the test JVM's coverage agent with configuration cache in embedded TestKit.
        GradleRunner.create()
                .withDebug(false)
                .withTestKitDir(cacheTestKitDir)
                .withProjectDir(projectDir)
                .withArguments(SCAN_TASK, BINDING_CLASS_ARGUMENT, '--configuration-cache', '--offline')
                .forwardOutput()
    }

    private GradleRunner embeddedRunner(String... arguments) {
        def runner = GradleRunner.create()
                .withProjectDir(testProjectDir)
                .withPluginClasspath()
                .withDebug(true)
        OfflineFixtureRepo.writeJSpecify(testProjectDir, runner.pluginClasspath)
        runner.withArguments(['--offline'] + arguments.toList())
    }

    private static File writeProject(File projectDir, String pluginDeclaration = "id '${OfflineFixtureRepo.PLUGIN_ID}'") {
        projectDir.mkdirs()
        new File(projectDir, 'settings.gradle').text = '''
rootProject.name = 'provider-conflict'
include 'consumer', 'provider'
'''
        def providerSource = new File(projectDir, 'provider/src/main/java/sample/ProviderBinding.java')
        providerSource.parentFile.mkdirs()
        providerSource.text = '''
package sample;

public final class ProviderBinding {}
'''
        new File(projectDir, 'provider/build.gradle').text = '''
plugins {
    id 'java-library'
}
'''
        def consumerDir = new File(projectDir, 'consumer')
        consumerDir.mkdirs()
        new File(consumerDir, 'build.gradle').text = '''
plugins {
    PLUGIN_DECLARATION
}

repositories {
LOCAL_REPOSITORY
}

dependencies {
    runtimeOnly project(':provider')
}

prunus {
    aot {
        enabled = true
        logRegistryClass = 'sample.Registry'
    }
}
'''.replace('PLUGIN_DECLARATION', pluginDeclaration).replace('LOCAL_REPOSITORY', OfflineFixtureRepo.repositoryBlock(4))
        consumerDir
    }
}
