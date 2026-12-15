package org.libprunus.core.plugin

import java.lang.module.ModuleDescriptor
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants
import org.libprunus.core.plugin.aot.fixture.IntegrationTestRepo
import org.libprunus.core.plugin.fixture.SampleDependencyVersions
import spock.lang.Specification
import spock.lang.TempDir

class LibprunusCorePluginIntegrationSpec extends Specification {

    private static final String SAMPLE_MODULE = 'sample.deployer'
    private static final String DECLARED_PROVIDER = 'sample.DeclaredBinding'

    @TempDir
    File testProjectDir

    @TempDir
    File anotherTestProjectDir

    def "verifyAotInstrumentation reuses configuration cache across consecutive real Gradle build runs"() {
        given:
        writeSampleProject(testProjectDir)

        when:
        def firstResult = GradleRunner.create()
                .withProjectDir(testProjectDir)
                .withPluginClasspath()
                .withArguments('verifyAotInstrumentation', '--configuration-cache')
                .build()
        def secondResult = GradleRunner.create()
            .withProjectDir(testProjectDir)
            .withPluginClasspath()
            .withArguments('verifyAotInstrumentation', '--configuration-cache')
            .build()

        then:
        firstResult.output.contains('BUILD SUCCESSFUL')
        firstResult.output.contains(':verifyAotInstrumentation')
        firstResult.output.contains('Configuration cache entry stored')
        secondResult.output.contains('BUILD SUCCESSFUL')
        secondResult.output.contains(':verifyAotInstrumentation')
        secondResult.output.contains('Reusing configuration cache')
    }

    def "plugin weaves compiled classes in different project paths"() {
        given:
        writeSampleProject(testProjectDir)
        writeSampleProject(anotherTestProjectDir)

        when:
        def firstResult = GradleRunner.create()
                .withProjectDir(testProjectDir)
                .withPluginClasspath()
                .withArguments('verifyAotInstrumentation')
                .build()

        and:
        def secondResult = GradleRunner.create()
                .withProjectDir(anotherTestProjectDir)
                .withPluginClasspath()
                .withArguments('verifyAotInstrumentation')
                .build()

        then:
        firstResult.output.contains('BUILD SUCCESSFUL')
        secondResult.output.contains('BUILD SUCCESSFUL')
        firstResult.output.readLines().any { it.contains(':byteBuddy') }
        secondResult.output.readLines().any { it.contains(':byteBuddy') }
    }

    def "compiled classes stay in classes/java/main and no Byte Buddy reroute happens when AOT is left disabled"() {
        given:
        writeAotDisabledProject(testProjectDir)

        when:
        def result = GradleRunner.create()
                .withProjectDir(testProjectDir)
                .withPluginClasspath()
                .withArguments('classes')
                .build()

        then:
        result.output.contains('BUILD SUCCESSFUL')
        new File(testProjectDir, 'build/classes/java/main/sample/PlainService.class').isFile()
        !new File(testProjectDir, 'build/classes/java/javaByteBuddyRaw').exists()
        !result.output.readLines().any { it.contains(':byteBuddy') }
    }

    def "byteBuddy task registers classes output directory as project-relative forward-slash path"() {
        given:
        writeSampleProjectWithPropertyInspectionTask(testProjectDir)

        when:
        def result = GradleRunner.create()
                .withProjectDir(testProjectDir)
                .withPluginClasspath()
                .withArguments('printByteBuddyClassesOutputDir')
                .build()

        then:
        def propLine = result.output.readLines().find { it.startsWith('CLASSES_DIR_PROP=') }
        propLine != null
        def propValue = propLine.substring('CLASSES_DIR_PROP='.length())
        !propValue.startsWith('/')
        !propValue.startsWith(testProjectDir.absolutePath)
        propValue.contains('classes')
        !propValue.contains('\\')
    }

    def "plugin fails fast when toStringWhitelist contains missing type"() {
        given:
        writeSampleProject(testProjectDir, ["sample.MissingWhitelistType"])

        when:
        def result = GradleRunner.create()
                .withProjectDir(testProjectDir)
                .withPluginClasspath()
                .withArguments('classes')
                .buildAndFail()

        then:
        !result.output.contains('BUILD SUCCESSFUL')
        result.output.contains('cannot find symbol')
        result.output.contains('MissingWhitelistType')
        def generatedBindingRoot = new File(testProjectDir, 'build/generated/classes/aot-binding/main/org/libprunus/aot/generated')
        !generatedBindingRoot.exists() || generatedBindingRoot.listFiles().length == 0
    }

    def "classes output contains the generated service provider and its registration"() {
        given:
        writeSampleProject(testProjectDir)

        when:
        def result = GradleRunner.create()
                .withProjectDir(testProjectDir)
                .withPluginClasspath()
                .withArguments('classes')
                .build()

        then:
        result.output.contains('BUILD SUCCESSFUL')
        def generatedRoot = new File(testProjectDir, 'build/' + PrunusPluginConstants.GENERATED_AOT_BINDING_DIR)
        def provider = new File(generatedRoot, PrunusPluginConstants.ABSTRACT_LOG_CONFIG_SERVICE_PATH).text.strip()
        provider.endsWith('.' + PrunusPluginConstants.GENERATED_AOT_BINDING_IMPL_SIMPLE_NAME)
        new File(generatedRoot, provider.replace('.', '/') + '.class').isFile()
    }

    def "closed named deployer jar initializes its generated binding on the module path"() {
        given:
        writeNamedSampleProject(testProjectDir)

        when:
        def result = GradleRunner.create()
                .withProjectDir(testProjectDir)
                .withPluginClasspath()
                .withArguments('verifyNamedAotRuntimeBinding')
                .build()

        then:
        result.output.contains('BUILD SUCCESSFUL')
        result.output.contains('Named deployer binding initialized')
    }

    def "weaving a named library leaves its descriptor without a generated binding provider"() {
        given:
        writeNamedSampleProject(testProjectDir)
        new File(testProjectDir, 'build.gradle') << '''
prunus.aot.mode.set(org.libprunus.core.plugin.aot.AotMode.LIBRARY)
'''

        when:
        def result = GradleRunner.create()
                .withProjectDir(testProjectDir)
                .withPluginClasspath()
                .withDebug(true)
                .withArguments('classes')
                .build()
        def descriptor = readWovenModule(testProjectDir)

        then:
        verifyAll {
            result.task(':byteBuddy')?.outcome == TaskOutcome.SUCCESS
            descriptor.name() == SAMPLE_MODULE
            descriptor.provides().empty
        }
    }

    def "weaving a named application leaves its declared binding provider as the only registration"() {
        given:
        writeNamedSampleProject(testProjectDir, DECLARED_PROVIDER)

        when:
        def result = GradleRunner.create()
                .withProjectDir(testProjectDir)
                .withPluginClasspath()
                .withDebug(true)
                .withArguments('classes')
                .build()
        def descriptor = readWovenModule(testProjectDir)

        then:
        verifyAll {
            result.task(':byteBuddy')?.outcome == TaskOutcome.SUCCESS
            descriptor.provides().size() == 1
            descriptor.provides()*.service() == [PrunusPluginConstants.ABSTRACT_LOG_CONFIG_FQCN]
            descriptor.provides()*.providers() == [[DECLARED_PROVIDER]]
        }
    }

    def "runtime classpath can load the generated binding through its service registration"() {
        given:
        writeSampleProject(testProjectDir)

        when:
        def result = GradleRunner.create()
                .withProjectDir(testProjectDir)
                .withPluginClasspath()
                .withArguments('verifyAotRuntimeBinding')
                .build()

        then:
        result.output.contains('BUILD SUCCESSFUL')
        result.output.contains(':verifyAotRuntimeBinding')
    }

    def "resolve task fails when explicit provider binding class property points to missing class"() {
        given:
        writeSampleProject(testProjectDir)
        writeExplicitBindingProperty(testProjectDir, 'sample.MissingBinding')

        when:
        def result = GradleRunner.create()
                .withProjectDir(testProjectDir)
                .withPluginClasspath()
                .withArguments('resolveLogConfigProviderConflict')
                .buildAndFail()

        then:
        !result.output.contains('BUILD SUCCESSFUL')
        result.output.contains(':resolveLogConfigProviderConflict')
        result.output.contains('Binding class sample.MissingBinding not found in classpath')
        !result.output.contains(':' + PrunusPluginConstants.GENERATE_AOT_BINDING_TASK)
    }

    def "resolve task succeeds when explicit provider binding class property points to existing runtime dependency class"() {
        given:
        writeSampleProject(testProjectDir)
        writeRuntimeOnlyDependencyForBindingClass(testProjectDir, 'sample.CustomBinding')
        writeExplicitBindingProperty(testProjectDir, 'sample.CustomBinding')

        when:
        def result = GradleRunner.create()
                .withProjectDir(testProjectDir)
                .withPluginClasspath()
                .withArguments('resolveLogConfigProviderConflict')
                .build()

        then:
        result.output.contains('BUILD SUCCESSFUL')
        result.output.contains(':resolveLogConfigProviderConflict')
    }

    def "build fails when a production package lacks @NullMarked (RequireExplicitNullMarking)"() {
        given:
        new File(testProjectDir, 'settings.gradle').text = """
rootProject.name = 'require-null-marking'
""".stripIndent()
        new File(testProjectDir, 'build.gradle').text = ('''
plugins {
    id 'org.libprunus.libprunus-core-plugin'
}

repositories {
LOCAL_REPOSITORY
    mavenCentral()
}
''').replace('LOCAL_REPOSITORY', IntegrationTestRepo.repositoryBlock(4))
        def sourceDir = new File(testProjectDir, 'src/main/java/sample')
        sourceDir.mkdirs()
        new File(sourceDir, 'Unmarked.java').text = '''
package sample;

public class Unmarked {}
'''

        when:
        def result = GradleRunner.create()
                .withProjectDir(testProjectDir)
                .withPluginClasspath()
                .withArguments('compileJava')
                .buildAndFail()

        then:
        !result.output.contains('BUILD SUCCESSFUL')
        result.output.contains('RequireExplicitNullMarking')
        result.output.contains('Unmarked.java')
    }

    private static void writeSampleProject(File projectDir) {
        writeSampleProject(projectDir, [])
    }

    private static void writeNamedSampleProject(File projectDir, String declaredProvider = '') {
        writeSampleProject(projectDir)
        new File(projectDir, 'build.gradle') << """
dependencies {
    implementation 'org.slf4j:slf4j-api:${SampleDependencyVersions.SLF4J}'
}

afterEvaluate {
    afterEvaluate {
        group = 'sample.deployment'
        version = '1.2.0'
    }
}

tasks.register('verifyNamedAotRuntimeBinding', JavaExec) {
    classpath = files(tasks.named('jar')) + configurations.runtimeClasspath
    javaLauncher.set(javaToolchains.launcherFor(java.toolchain))
    mainModule.set('${SAMPLE_MODULE}')
    mainClass.set('sample.BindingProbe')
    timeout.set(java.time.Duration.ofMinutes(1))
}
"""
        def serviceName = PrunusPluginConstants.ABSTRACT_LOG_CONFIG_FQCN
        def provides = declaredProvider.isEmpty() ? '' : "    provides ${serviceName} with ${declaredProvider};\n"
        new File(projectDir, 'src/main/java/module-info.java').text = """
module ${SAMPLE_MODULE} {
    requires org.libprunus.core;
${provides}}
"""
        if (!declaredProvider.isEmpty()) {
            new File(projectDir, 'src/main/java/sample/DeclaredBinding.java').text = '''
package sample;

import org.libprunus.core.log.runtime.AbstractLogConfig;

public final class DeclaredBinding extends AbstractLogConfig {
    private static final int MESSAGE_LENGTH = 640;

    @Override
    public int getMaxMessageLength() {
        return MESSAGE_LENGTH;
    }

    @Override
    public boolean isWhitelisted(Class<?> type) {
        return false;
    }
}
'''
        }
        new File(projectDir, 'src/main/java/sample/BindingProbe.java').text = '''
package sample;

import org.libprunus.core.log.runtime.LogRuntime;

public final class BindingProbe {
    public static void main(String[] args) {
        var descriptor = BindingProbe.class.getModule().getDescriptor();
        if (descriptor == null || descriptor.isOpen() || !descriptor.opens().isEmpty()) {
            throw new AssertionError("Expected a closed named deployer module");
        }
        if (LogRuntime.isBindingInitialized()) {
            throw new AssertionError("Expected an uninitialized binding");
        }
        LogRuntime.invokeCallsiteBinding(BindingProbe.class.getClassLoader());
        if (!LogRuntime.isBindingInitialized()) {
            throw new AssertionError("The deployer binding did not initialize");
        }
        System.out.println("Named deployer binding initialized");
    }
}
'''
    }

    private static ModuleDescriptor readWovenModule(File projectDir) {
        def descriptorPath = 'build/classes/java/main/' + PrunusPluginConstants.MODULE_DESCRIPTOR_PATH
        new File(projectDir, descriptorPath).withInputStream { ModuleDescriptor.read(it) }
    }

    private static void writeAotDisabledProject(File projectDir) {
        new File(projectDir, 'settings.gradle').text = """
rootProject.name = 'aot-disabled-app'
""".stripIndent()
        new File(projectDir, 'build.gradle').text = ('''
plugins {
    id 'org.libprunus.libprunus-core-plugin'
}

repositories {
LOCAL_REPOSITORY
    mavenCentral()
}

tasks.withType(JavaCompile).configureEach {
    options.errorprone.disable('RequireExplicitNullMarking')
}
''').replace('LOCAL_REPOSITORY', IntegrationTestRepo.repositoryBlock(4))
        def sourceDir = new File(projectDir, 'src/main/java/sample')
        sourceDir.mkdirs()
        new File(sourceDir, 'PlainService.java').text = '''
package sample;

public class PlainService {
    public String greet(String name) {
        return "hi " + name;
    }
}
'''
    }

    private static void writeExplicitBindingProperty(File projectDir, String bindingClassName) {
        new File(projectDir, 'gradle.properties').text = "prunus.aot.provider.bindingClass=${bindingClassName}\n"
    }

    private static void writeRuntimeOnlyDependencyForBindingClass(File projectDir, String fullyQualifiedClassName) {
        int dot = fullyQualifiedClassName.lastIndexOf('.')
        String classEntry = (dot > 0 ? fullyQualifiedClassName.replace('.', '/') : fullyQualifiedClassName) + '.class'
        File libsDir = new File(projectDir, 'libs')
        libsDir.mkdirs()
        File jar = new File(libsDir, 'custom-binding.jar')
        new JarOutputStream(new FileOutputStream(jar)).withCloseable { jarOutputStream ->
            jarOutputStream.putNextEntry(new JarEntry(classEntry))
            jarOutputStream.write(new byte[0])
            jarOutputStream.closeEntry()
        }
        new File(projectDir, 'build.gradle') << "\ndependencies {\n    runtimeOnly files('libs/custom-binding.jar')\n}\n"
    }

    private static void writeSampleProject(File projectDir, List<String> toStringWhitelist) {
        def whitelistAnnotation = toStringWhitelist.isEmpty()
            ? ""
            : "@DirectToStringWhitelist({${toStringWhitelist.collect { "${it}.class" }.join(', ')}})"
        def coreVersion = IntegrationTestRepo.CORE_VERSION
        new File(projectDir, 'settings.gradle').text = """
rootProject.name = 'sample-app'
""".stripIndent()
        new File(projectDir, 'build.gradle').text = ('''
plugins {
    id 'org.libprunus.libprunus-core-plugin'
}

prunus {
    aot {
        enabled = true
        logRegistryClass = 'org.libprunus.aot.LogContextRegistry'
    }
}

repositories {
LOCAL_REPOSITORY
    mavenCentral()
}

tasks.withType(JavaCompile).configureEach {
    options.errorprone.disable('RequireExplicitNullMarking')
}

dependencies {
    implementation 'org.libprunus:libprunus-core:0.0.1-SNAPSHOT'
    runtimeOnly 'ch.qos.logback:logback-classic:1.5.16'
}

def mainClassesDir = layout.buildDirectory.dir('classes/java/main')
def mainRuntimeClasspath = sourceSets.main.runtimeClasspath

tasks.register('verifyAotInstrumentation') {
    dependsOn tasks.named('classes')
    doLast {
        def classesDir = mainClassesDir.get().asFile
        def runtimeUrls = mainRuntimeClasspath.files.collect { it.toURI().toURL() } as URL[]
        def loader = new URLClassLoader(runtimeUrls, ClassLoader.systemClassLoader)
        def loggableType = loader.loadClass('org.libprunus.core.log.runtime.Loggable')
        ['sample.UserDto', 'sample.NestedDto', 'sample.ChildDto', 'sample.LargeDto',
         'sample.PointDto', 'sample.BaseDto', 'sample.MiddleDto', 'sample.DeepDto',
         'sample.FilteredFieldDto', 'sample.OuterContainer$InnerDto',
         'sample.MismatchBaseDto', 'sample.MismatchChildDto'].each { className ->
            def cls = loader.loadClass(className)
            assert loggableType.isAssignableFrom(cls), "$className must implement Loggable"
            assert cls.getDeclaredMethods().any { m -> m.name == '_libprunus_render' && m.parameterTypes.length == 1 }, "$className must have _libprunus_render"
        }
        def serviceType = loader.loadClass('sample.SampleService')
        assert !loggableType.isAssignableFrom(serviceType), 'SampleService must not implement Loggable'
        def mismatchType = loader.loadClass('sample.MismatchChildDto')
        def mismatchText = mismatchType.getDeclaredConstructor().newInstance().toString()
        assert mismatchText.startsWith('MismatchChildDto('), 'MismatchChildDto must remain loadable and renderable when inherited private field getter descriptor mismatches'
        def userContent = new String(new File(classesDir, 'sample/UserDto.class').bytes, 'ISO-8859-1')
        assert userContent.contains('UserDto(name='), 'UserDto must render name field label'
        def largeContent = new String(new File(classesDir, 'sample/LargeDto.class').bytes, 'ISO-8859-1')
        assert largeContent.contains('LargeDto(value0='), 'LargeDto must render first of 10 fields'
        assert largeContent.contains(', value9='), 'LargeDto must render last of 10 fields'
        def pointContent = new String(new File(classesDir, 'sample/PointDto.class').bytes, 'ISO-8859-1')
        assert pointContent.contains('PointDto(x='), 'PointDto record must render x component'
        assert pointContent.contains(', y='), 'PointDto record must render y component'
        def deepContent = new String(new File(classesDir, 'sample/DeepDto.class').bytes, 'ISO-8859-1')
        assert deepContent.contains('DeepDto(deep='), 'DeepDto must render own field'
        assert deepContent.contains(', extra='), 'DeepDto must render MiddleDto.extra from inheritance'
        assert deepContent.contains(', message='), 'DeepDto must render BaseDto.message from deep inheritance'
        def filteredContent = new String(new File(classesDir, 'sample/FilteredFieldDto.class').bytes, 'ISO-8859-1')
        assert filteredContent.contains('FilteredFieldDto(visible='), 'FilteredFieldDto must render visible field'
        assert !filteredContent.contains('logger='), 'FilteredFieldDto must not render static logger field'
        assert !filteredContent.contains('$jacocoData='), 'FilteredFieldDto must not render dollar-sign field'
        def innerContent = new String(new File(classesDir, 'sample/OuterContainer$InnerDto.class').bytes, 'ISO-8859-1')
        assert innerContent.contains('InnerDto(value='), 'InnerDto must render own value field'
        assert !innerContent.contains('this$0='), 'InnerDto must not render synthetic outer reference field'
        def serviceContent = new String(new File(classesDir, 'sample/SampleService.class').bytes, 'ISO-8859-1')
        assert serviceContent.contains('|> [ENTER] SampleService.work(input='), 'SampleService.work must have entry log'
        assert serviceContent.contains('|< [EXIT] SampleService.work(value='), 'SampleService.work must have exit log'
        assert serviceContent.contains('|> [ENTER] SampleService.classify(n='), 'SampleService.classify must have entry log'
        assert serviceContent.contains('|< [EXIT] SampleService.classify(value='), 'SampleService.classify must have exit log at each return path'

    }
}

tasks.register('verifyAotRuntimeBinding') {
    dependsOn tasks.named('classes')
    doLast {
        def runtimeUrls = mainRuntimeClasspath.files.collect { it.toURI().toURL() } as URL[]
        new URLClassLoader(runtimeUrls, ClassLoader.systemClassLoader).withCloseable { loader ->
            def logRuntime = loader.loadClass('org.libprunus.core.log.runtime.LogRuntime')
            def initialized = logRuntime.getMethod('isBindingInitialized')
            assert !initialized.invoke(null)
            logRuntime.getMethod('invokeCallsiteBinding', ClassLoader).invoke(null, loader)
            assert initialized.invoke(null)
        }
    }
}

''').replace('LOCAL_REPOSITORY', IntegrationTestRepo.repositoryBlock(4)).replace('0.0.1-SNAPSHOT', coreVersion).replace('logback-classic:1.5.16', "logback-classic:${SampleDependencyVersions.LOGBACK}")
        def sourceDir = new File(projectDir, 'src/main/java/sample')
        sourceDir.mkdirs()
        new File(sourceDir, 'SampleService.java').text = '''
package sample;

public class SampleService {
    public String work(String input) {
        return input;
    }

    public String classify(int n) {
        if (n > 0) {
            return "positive";
        }
        if (n < 0) {
            return "negative";
        }
        return "zero";
    }
}
'''
        new File(sourceDir, 'UserDto.java').text = '''
package sample;

import org.libprunus.core.log.annotation.Sensitive;

public class UserDto {
    public String name;
    @Sensitive
    public String password;
}
'''
        new File(sourceDir, 'LargeDto.java').text = '''
package sample;

public class LargeDto {
    public String value0;
    public String value1;
    public String value2;
    public String value3;
    public String value4;
    public String value5;
    public String value6;
    public String value7;
    public String value8;
    public String value9;
}
'''
        new File(sourceDir, 'ChildDto.java').text = '''
package sample;

public class ChildDto {
    public String message;
}
'''
        new File(sourceDir, 'NestedDto.java').text = '''
package sample;

public class NestedDto {
    public String message;
    public ChildDto child;
}
'''
        new File(sourceDir, 'PointDto.java').text = '''
package sample;

public record PointDto(int x, int y) {
}
'''
        new File(sourceDir, 'BaseDto.java').text = '''
package sample;

public class BaseDto {
    public String message;
}
'''
        new File(sourceDir, 'MiddleDto.java').text = '''
package sample;

public class MiddleDto extends BaseDto {
    public String extra;
}
'''
        new File(sourceDir, 'DeepDto.java').text = '''
package sample;

public class DeepDto extends MiddleDto {
    public String deep;
}
'''
        new File(sourceDir, 'FilteredFieldDto.java').text = '''
package sample;

public class FilteredFieldDto {
    public String visible;
    public static String logger;
    public String $jacocoData;
}
'''
        new File(sourceDir, 'OuterContainer.java').text = '''
package sample;

public class OuterContainer {
    public class InnerDto {
        public String value;
    }
}
'''
        new File(sourceDir, 'MismatchUserId.java').text = '''
package sample;

public record MismatchUserId(long value) {
}
'''
        new File(sourceDir, 'MismatchBaseDto.java').text = '''
package sample;

public class MismatchBaseDto {
    private long id = 7L;

    public MismatchUserId getId() {
        return new MismatchUserId(id);
    }
}
'''
        new File(sourceDir, 'MismatchChildDto.java').text = '''
package sample;

public class MismatchChildDto extends MismatchBaseDto {
    public String name = "ok";
}
'''
        def registryDir = new File(projectDir, 'src/main/java/org/libprunus/aot')
        registryDir.mkdirs()
        new File(registryDir, 'LogContextRegistry.java').text = '''
package org.libprunus.aot;

import org.libprunus.core.log.annotation.DirectToStringWhitelist;
import org.libprunus.core.log.annotation.LogRegistry;
import org.libprunus.core.log.annotation.MethodLoggingProfile;
import org.libprunus.core.log.annotation.MethodLoggingProfiles;
import org.libprunus.core.log.annotation.ToStringProfile;

@LogRegistry
@MethodLoggingProfiles({
    @MethodLoggingProfile(includePackages = {"sample"}, includeClassSuffixes = {"Service", "Dto"})
})
@ToStringProfile(includePackages = {"sample"}, includeClassSuffixes = {"Dto"})
''' + whitelistAnnotation + '''
public class LogContextRegistry {
}
'''
    }

    private static void writeSampleProjectWithPropertyInspectionTask(File projectDir) {
        def coreVersion = IntegrationTestRepo.CORE_VERSION
        new File(projectDir, 'settings.gradle').text = """
rootProject.name = 'sample-app'
""".stripIndent()
        new File(projectDir, 'build.gradle').text = ('''
plugins {
    id 'org.libprunus.libprunus-core-plugin'
}

prunus {
    aot {
        enabled = true
        logRegistryClass = 'org.libprunus.aot.LogContextRegistry'
    }
}

repositories {
LOCAL_REPOSITORY
    mavenCentral()
}

tasks.withType(JavaCompile).configureEach {
    options.errorprone.disable('RequireExplicitNullMarking')
}

dependencies {
    implementation 'org.libprunus:libprunus-core:0.0.1-SNAPSHOT'
}

tasks.register('printByteBuddyClassesOutputDir') {
    doLast {
        def bbTask = tasks.getByName('byteBuddy')
        println "CLASSES_DIR_PROP=${bbTask.inputs.properties['prunusAotClassesOutputDir']}"
    }
}
''').replace('LOCAL_REPOSITORY', IntegrationTestRepo.repositoryBlock(4)).replace('0.0.1-SNAPSHOT', coreVersion)
        def sourceDir = new File(projectDir, 'src/main/java/sample')
        sourceDir.mkdirs()
        new File(sourceDir, 'Dummy.java').text = '''
package sample;

public class Dummy {}
'''
        def registryDir = new File(projectDir, 'src/main/java/org/libprunus/aot')
        registryDir.mkdirs()
        new File(registryDir, 'LogContextRegistry.java').text = '''
package org.libprunus.aot;

import org.libprunus.core.log.annotation.LogRegistry;

@LogRegistry
public class LogContextRegistry {}
'''
    }
}
