package org.libprunus.core.plugin.aot

import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.ABSTRACT_LOG_CONFIG_FQCN
import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.GENERATED_AOT_BINDING_DIR
import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.GENERATED_LIBRARY_WHITELIST_DIR
import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.RESOLVE_LOG_CONFIG_PROVIDER_CONFLICT_TASK
import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.SPI_SERVICES_DIR
import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.WHITELIST_RESOURCE_PATH

import java.util.jar.JarFile
import net.bytebuddy.jar.asm.ClassReader
import net.bytebuddy.jar.asm.ClassVisitor
import net.bytebuddy.jar.asm.MethodVisitor
import net.bytebuddy.jar.asm.Opcodes
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.TaskOutcome
import org.libprunus.core.plugin.aot.fixture.IntegrationTestRepo
import org.libprunus.core.plugin.aot.fixture.OfflineFixtureRepo
import org.libprunus.core.plugin.aot.fixture.SiblingClasspathProbe
import org.libprunus.core.plugin.aot.fixture.TestKitDaemon
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir

class AotConfigurerSiblingClasspathIntegrationSpec extends Specification {

    private static final String PROVIDER_BINDING = 'sample.ProviderBinding'
    private static final String CONSUMER_REGISTRY = 'sample.ConsumerRegistry'
    private static final String CONSUMER_JAR_TASK = ':consumer:jar'
    private static final String PROVIDER_JAR_TASK = ':provider:jar'
    private static final String PROVIDER_COMPILE_TASK = ':provider:compileJava'
    private static final String PROVIDER_RESOURCES_TASK = ':provider:processResources'
    private static final String PROVIDER_WHITELIST_TASK = ':provider:generateLibraryWhitelist'
    private static final String LIBRARY_WHITELIST_TASK = ':consumer:generateLibraryWhitelist'
    private static final String AOT_BINDING_TASK = ':consumer:generateAotBinding'
    private static final String BINDING_DESCRIPTOR = "${SPI_SERVICES_DIR}/${ABSTRACT_LOG_CONFIG_FQCN}"
    private static final String PROVIDER_BINDING_CLASS = PROVIDER_BINDING.replace('.', '/') + '.class'
    private static final String PROBE_TASK = ':consumer:probeSiblingClasspath'
    private static final List<String> PROBE_ARGUMENTS =
            ['-PconsumerMode=APPLICATION', '--console=plain', '--no-build-cache', '--no-configuration-cache']

    @Shared
    @TempDir
    File fixture

    def setupSpec() {
        SiblingClasspathProbe.writeRepository(fixture)
        write('settings.gradle', '''
rootProject.name = 'sibling-aot-classpath'
include 'provider', 'consumer'
''')
        write('build.gradle', """
plugins {
    id 'org.libprunus.libprunus-core-plugin' apply false
}

subprojects {
    apply plugin: 'org.libprunus.libprunus-core-plugin'

    prunus.javaBuild {
        pitestCheckEnabled = false
    }

    repositories {
${IntegrationTestRepo.repositoryBlock(8)}
${OfflineFixtureRepo.repositoryBlock(8)}
    }

    dependencies {
        implementation 'org.libprunus:libprunus-core:${IntegrationTestRepo.CORE_VERSION}'
    }

    configurations.errorprone.dependencies.clear()
    tasks.withType(JavaCompile).configureEach { options.errorprone.enabled = false }
    spotless.enforceCheck = false
}

if (providers.gradleProperty('probeSiblingClasspath').isPresent()) {
    apply from: 'sibling-classpath.gradle'
}
""")
        write('sibling-classpath.gradle', SiblingClasspathProbe.BUILD_SCRIPT)
        write('provider/build.gradle', """
apply plugin: 'java-library'

prunus.aot {
    enabled = true
    mode = org.libprunus.core.plugin.aot.AotMode.LIBRARY
    logRegistryClass = '${PROVIDER_BINDING}'
}
""")
        write('provider/src/main/java/sample/ProviderBinding.java', '''package sample;

import org.libprunus.core.log.annotation.DirectToStringWhitelist;
import org.libprunus.core.log.annotation.LogRegistry;
import org.libprunus.core.log.runtime.AbstractLogConfig;

@LogRegistry
@DirectToStringWhitelist(ProviderBinding.class)
public final class ProviderBinding extends AbstractLogConfig {
    @Override
    public int getMaxMessageLength() {
        return 512;
    }

    @Override
    public boolean isWhitelisted(Class<?> type) {
        return type == ProviderBinding.class;
    }
}
''')
        write("provider/src/main/resources/${BINDING_DESCRIPTOR}", "${PROVIDER_BINDING}\n")
        write('consumer/build.gradle', """
dependencies {
    runtimeOnly project(':provider')
}

prunus.aot {
    enabled = true
    mode = org.libprunus.core.plugin.aot.AotMode.valueOf(providers.gradleProperty('consumerMode').get())
    logRegistryClass = '${CONSUMER_REGISTRY}'
}

def providerBuild = rootProject.layout.projectDirectory.dir('provider/build')
tasks.withType(org.libprunus.core.plugin.aot.task.GenerateAotBindingTask).configureEach {
    doLast { bindingTask ->
        def runtimeRoots = bindingTask.runtimeClasspath.files
        assert runtimeRoots.contains(providerBuild.dir('${GENERATED_LIBRARY_WHITELIST_DIR}').asFile)
        assert !runtimeRoots.contains(providerBuild.file('libs/provider.jar').asFile)
    }
}
""")
        write('consumer/src/main/java/sample/ConsumerRegistry.java', '''package sample;

import org.libprunus.core.log.annotation.DirectToStringWhitelist;
import org.libprunus.core.log.annotation.LogRegistry;

@LogRegistry
@DirectToStringWhitelist(ConsumerRegistry.class)
public final class ConsumerRegistry {}
''')
    }

    def "library #lifecycle produces the expected JARs and whitelist without the provider entry in consumer output"() {
        given:
        def whitelistFile = new File(fixture, "consumer/build/${GENERATED_LIBRARY_WHITELIST_DIR}${WHITELIST_RESOURCE_PATH}")

        when:
        def result = runLifecycle(lifecycle, AotMode.LIBRARY)
        def entries = whitelistFile.isFile() ? whitelistFile.readLines('UTF-8') : []
        def providerEntryPresent = PROVIDER_BINDING in entries

        then:
        verifyAll {
            result.task(LIBRARY_WHITELIST_TASK)?.outcome == expectedOutcome
            result.task(PROVIDER_JAR_TASK)?.outcome == expectedProviderJarOutcome
            !builtBefore(result, LIBRARY_WHITELIST_TASK)
            whitelistFile.isFile() == (expectedOutcome == TaskOutcome.SUCCESS)
            !providerEntryPresent
            entries == expectedEntries
            verifyConsumerJar(result, expectedEntries)
            verifyProviderJar(result)
        }

        where:
        lifecycle || expectedOutcome     | expectedProviderJarOutcome | expectedEntries
        'classes' || null                | null                       | []
        'jar'     || TaskOutcome.SUCCESS | null                       | [CONSUMER_REGISTRY]
        'check'   || TaskOutcome.SUCCESS | TaskOutcome.SUCCESS        | [CONSUMER_REGISTRY]
    }

    def "library #lifecycle builds the provider class and service descriptor before skipping the consumer conflict scan"() {
        given:
        def scanTask = ":consumer:${RESOLVE_LOG_CONFIG_PROVIDER_CONFLICT_TASK}"
        def providerClass = new File(fixture, "provider/build/classes/java/main/${PROVIDER_BINDING_CLASS}")
        def providerDescriptor = new File(fixture, "provider/build/resources/main/${BINDING_DESCRIPTOR}")

        when:
        def result = runLifecycle(lifecycle, AotMode.LIBRARY)
        def scan = result.task(scanTask)
        def compile = result.task(':provider:compileJava')
        def resources = result.task(':provider:processResources')

        then:
        verifyAll {
            scan?.outcome == TaskOutcome.SKIPPED
            compile?.outcome == TaskOutcome.SUCCESS
            resources?.outcome == TaskOutcome.SUCCESS
            result.tasks.indexOf(compile) < result.tasks.indexOf(scan)
            result.tasks.indexOf(resources) < result.tasks.indexOf(scan)
            providerClass.isFile()
            providerDescriptor.readLines('UTF-8') == [PROVIDER_BINDING]
        }

        where:
        lifecycle << ['jar', 'check']
    }

    def "application #lifecycle builds sibling classes, resources and whitelist before generating its binding"() {
        when:
        def result = runLifecycle(lifecycle, AotMode.APPLICATION)
        def entries = bindingStringConstants()
        def providerEntryPresent = PROVIDER_BINDING in entries

        then:
        verifyAll {
            result.task(AOT_BINDING_TASK)?.outcome == TaskOutcome.SUCCESS
            CONSUMER_REGISTRY in entries
            succeededBefore(result, PROVIDER_COMPILE_TASK, AOT_BINDING_TASK)
            succeededBefore(result, PROVIDER_RESOURCES_TASK, AOT_BINDING_TASK)
            succeededBefore(result, PROVIDER_WHITELIST_TASK, AOT_BINDING_TASK)
            providerEntryPresent
            verifyProviderJar(result)
        }

        where:
        lifecycle << ['classes', 'jar', 'check']
    }

    def "application runtime artifact views read the sibling binding and whitelist without building any JAR"() {
        given:
        resetProjectOutputs()

        when:
        def probe = probeSiblingClasspath()
        def inventory = SiblingClasspathProbe.inventory(fixture)
        def classDirectory = new File(inventory.classes)
        def resourceDirectories = inventory.resources.collect { new File(it) }
        def moduleFiles = inventory.modules.collect { new File(it) }
        def classFile = new File(classDirectory, PROVIDER_BINDING_CLASS)
        def descriptorRoot = siblingResourceRoot(resourceDirectories, BINDING_DESCRIPTOR)
        def whitelistRoot = siblingResourceRoot(resourceDirectories, WHITELIST_RESOURCE_PATH)

        then:
        verifyAll {
            probe.task(PROBE_TASK)?.outcome == TaskOutcome.SUCCESS
            probe.tasks.every { !it.path.endsWith(':jar') }
            !providerJar().exists()
            classDirectory.isDirectory()
            resourceDirectories.size() == 2
            resourceDirectories.every { it.isDirectory() }
            classFile.isFile()
            new File(descriptorRoot, BINDING_DESCRIPTOR).readLines('UTF-8') == [PROVIDER_BINDING]
            whitelistRoot != descriptorRoot
            new File(whitelistRoot, WHITELIST_RESOURCE_PATH).readLines('UTF-8') == [PROVIDER_BINDING]
            moduleFiles*.name.sort() == SiblingClasspathProbe.expectedModuleJars()
            moduleFiles.every { it.isFile() }
        }
    }

    def "provider JAR preserves the sibling binding class and service descriptor bytes read from runtime directories"() {
        given:
        resetProjectOutputs()
        probeSiblingClasspath()
        def inventory = SiblingClasspathProbe.inventory(fixture)
        def descriptorRoot = siblingResourceRoot(inventory.resources.collect { new File(it) }, BINDING_DESCRIPTOR)
        def descriptorBytes = new File(descriptorRoot, BINDING_DESCRIPTOR).bytes
        def classBytes = new File(new File(inventory.classes), PROVIDER_BINDING_CLASS).bytes

        when:
        def packaged = SiblingClasspathProbe.runner(fixture, [PROVIDER_JAR_TASK] + PROBE_ARGUMENTS)
                .withDebug(false).forwardOutput().build()
        def mismatches = new JarFile(providerJar()).withCloseable { archive ->
            [descriptor: Arrays.mismatch(SiblingClasspathProbe.readEntry(archive, BINDING_DESCRIPTOR), descriptorBytes),
             providerClass: Arrays.mismatch(SiblingClasspathProbe.readEntry(archive, PROVIDER_BINDING_CLASS), classBytes)]
        }

        then:
        verifyAll {
            packaged.task(PROVIDER_JAR_TASK)?.outcome == TaskOutcome.SUCCESS
            descriptorBytes.length > 0
            classBytes.length > 0
            mismatches.descriptor == -1
            mismatches.providerClass == -1
        }
    }

    def cleanupSpec() {
        TestKitDaemon.stop(SiblingClasspathProbe.testKitDirectory(fixture))
    }

    private void resetProjectOutputs() {
        ['provider', 'consumer'].each { project ->
            def buildDir = new File(fixture, "${project}/build")
            assert !buildDir.exists() || buildDir.deleteDir()
        }
        assert !providerJar().exists()
    }

    private BuildResult runLifecycle(String lifecycle, AotMode mode) {
        resetProjectOutputs()
        SiblingClasspathProbe.runner(fixture, [":consumer:${lifecycle}".toString(), "-PconsumerMode=${mode}".toString(), '--console=plain',
            '--no-build-cache', '--no-configuration-cache'])
                .withDebug(true)
                .build()
    }

    private BuildResult probeSiblingClasspath() {
        SiblingClasspathProbe.runner(fixture, [PROBE_TASK, '-PprobeSiblingClasspath'] + PROBE_ARGUMENTS)
                .withDebug(false).forwardOutput().build()
    }

    private void write(String path, String content) {
        def target = new File(fixture, path)
        target.parentFile.mkdirs()
        target.setText(content, 'UTF-8')
    }

    private File providerJar() {
        new File(fixture, 'provider/build/libs/provider.jar')
    }

    private void verifyConsumerJar(BuildResult result, List<String> expectedEntries) {
        def jar = new File(fixture, 'consumer/build/libs/consumer.jar')
        def expectedOutcome = expectedEntries ? TaskOutcome.SUCCESS : null
        assert result.task(CONSUMER_JAR_TASK)?.outcome == expectedOutcome
        assert jar.isFile() == (expectedOutcome == TaskOutcome.SUCCESS)
        if (jar.isFile()) {
            new JarFile(jar).withCloseable { archive ->
                def whitelist = archive.getJarEntry(WHITELIST_RESOURCE_PATH)
                assert whitelist != null
                archive.getInputStream(whitelist).withCloseable {
                    assert it.readLines('UTF-8') == expectedEntries
                }
            }
        }
    }

    private void verifyProviderJar(BuildResult result) {
        def jar = providerJar()
        assert jar.isFile() == (result.task(PROVIDER_JAR_TASK)?.outcome == TaskOutcome.SUCCESS)
        if (jar.isFile()) {
            new JarFile(jar).withCloseable { archive ->
                def whitelist = archive.getJarEntry(WHITELIST_RESOURCE_PATH)
                assert whitelist != null
                assert archive.getInputStream(whitelist).readLines('UTF-8') == [PROVIDER_BINDING]
                def descriptor = archive.getJarEntry(BINDING_DESCRIPTOR)
                assert descriptor != null
                assert archive.getInputStream(descriptor).readLines('UTF-8') == [PROVIDER_BINDING]
                assert archive.getJarEntry(PROVIDER_BINDING.replace('.', '/') + '.class') != null
            }
        }
    }

    private Set<String> bindingStringConstants() {
        def bindingDir = new File(fixture, "consumer/build/${GENERATED_AOT_BINDING_DIR}")
        def descriptor = new File(bindingDir, BINDING_DESCRIPTOR)
        if (!descriptor.isFile()) {
            return Collections.emptySet()
        }
        def bindingName = descriptor.getText('UTF-8').trim()
        def classFile = new File(bindingDir, bindingName.replace('.', '/') + '.class')
        Set<String> constants = new LinkedHashSet<>()
        new ClassReader(classFile.bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            MethodVisitor visitMethod(int access, String name, String methodDescriptor, String signature, String[] exceptions) {
                if (name != '<clinit>') {
                    return null
                }
                new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    void visitLdcInsn(Object value) {
                        if (value instanceof String) {
                            constants.add(value)
                        }
                    }
                }
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES)
        constants
    }

    private static boolean builtBefore(BuildResult result, String task) {
        succeededBefore(result, PROVIDER_JAR_TASK, task)
    }

    private static boolean succeededBefore(BuildResult result, String producer, String consumer) {
        def tasks = result.tasks*.path
        result.task(producer)?.outcome == TaskOutcome.SUCCESS &&
                tasks.indexOf(producer) < tasks.indexOf(consumer)
    }

    private static File siblingResourceRoot(List<File> roots, String path) {
        def matchingRoots = roots.findAll { new File(it, path).isFile() }
        assert matchingRoots.size() == 1: "Expected one sibling resource directory containing ${path}"
        matchingRoots.first()
    }
}
