package org.libprunus.core.log.runtime

import java.lang.classfile.AnnotationValue
import java.lang.classfile.Attributes
import java.lang.classfile.ClassFile
import java.lang.invoke.MethodType
import java.nio.file.Files
import java.nio.file.Path
import javax.tools.ToolProvider
import org.libprunus.core.config.ConfigurationRepository
import org.libprunus.core.log.annotation.MethodLoggingProfile
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir

// A consumer compiled against the fixture signatures must link against the runtime classes.
class LogRuntimeBinaryCompatibilityIntegrationSpec extends Specification {

    private static final int ACC_PUBLIC = 0x0001
    private static final int ACC_PROTECTED = 0x0004
    private static final int ACC_STATIC = 0x0008
    private static final int ACC_SYNCHRONIZED = 0x0020
    private static final int ACC_SYNTHETIC = 0x1000
    private static final int ACC_ENUM = 0x4000
    private static final int ACC_ANNOTATION = 0x2000
    private static final String LOG_LEVEL_DESCRIPTOR = 'Lorg/libprunus/core/log/runtime/LogLevel;'
    private static final String PROFILE_DESCRIPTOR = 'Lorg/libprunus/core/log/annotation/MethodLoggingProfile;'

    private static final Map<String, String> FIXTURE_API_SOURCES = [
            'org/libprunus/core/log/runtime/LogLevel.java'         : '''
package org.libprunus.core.log.runtime;

public enum LogLevel {
    TRACE, DEBUG, INFO, WARN, ERROR, OFF;

    public boolean isEnabled(org.slf4j.Logger logger) {
        return false;
    }
}
''',
            'org/libprunus/core/log/runtime/LogRuntimeConfig.java' : '''
package org.libprunus.core.log.runtime;

public record LogRuntimeConfig(boolean enabled) {}
''',
            'org/libprunus/core/config/CoreRuntimeConfig.java'     : '''
package org.libprunus.core.config;

import org.libprunus.core.log.runtime.LogRuntimeConfig;

public record CoreRuntimeConfig(LogRuntimeConfig log) {}
''',
            'org/libprunus/core/log/runtime/LogRuntime.java'       : '''
package org.libprunus.core.log.runtime;

import java.util.function.Supplier;

public final class LogRuntime {
    private LogRuntime() {}

    public static synchronized void linkToDataPlane(Supplier<LogRuntimeConfig> configSupplier) {}

    public static boolean isEnabled() {
        return false;
    }
}
''',
            'org/libprunus/core/log/annotation/LogRegistry.java'   : '''
package org.libprunus.core.log.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface LogRegistry {}
''',
            'org/libprunus/core/log/annotation/MethodLoggingProfile.java': '''
package org.libprunus.core.log.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.libprunus.core.log.runtime.LogLevel;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.CLASS)
public @interface MethodLoggingProfile {
    String[] includePackages() default {};

    String[] excludePackages() default {};

    String[] includeClassSuffixes() default {};

    String[] fields() default {};

    LogLevel entryLevel() default LogLevel.INFO;

    LogLevel exitLevel() default LogLevel.INFO;
}
''',
    ]

    private static final String CONSUMER_SOURCE = '''
package consumer.fixture;

import java.util.concurrent.atomic.AtomicReference;
import org.libprunus.core.config.CoreRuntimeConfig;
import org.libprunus.core.log.annotation.LogRegistry;
import org.libprunus.core.log.annotation.MethodLoggingProfile;
import org.libprunus.core.log.runtime.LogLevel;
import org.libprunus.core.log.runtime.LogRuntime;
import org.libprunus.core.log.runtime.LogRuntimeConfig;

@LogRegistry
@MethodLoggingProfile(
        includePackages = "consumer",
        includeClassSuffixes = "Service",
        entryLevel = LogLevel.DEBUG,
        exitLevel = LogLevel.OFF)
public final class FixtureConsumer {

    private FixtureConsumer() {}

    public static AtomicReference<CoreRuntimeConfig> link(boolean enabled) {
        AtomicReference<CoreRuntimeConfig> reference =
                new AtomicReference<>(new CoreRuntimeConfig(new LogRuntimeConfig(enabled)));
        LogRuntime.linkToDataPlane(() -> reference.get().log());
        return reference;
    }

    public static void publish(AtomicReference<CoreRuntimeConfig> reference, boolean enabled) {
        reference.set(new CoreRuntimeConfig(new LogRuntimeConfig(enabled)));
    }

    public static boolean accessorEnabled(AtomicReference<CoreRuntimeConfig> reference) {
        return reference.get().log().enabled();
    }

    public static boolean runtimeEnabled() {
        return LogRuntime.isEnabled();
    }

    public static String levelName() {
        return LogLevel.DEBUG.name();
    }
}
'''

    @Shared
    @TempDir
    Path workDirectory

    @Shared
    Path fixtureApiClasses

    @Shared
    Path consumerClasses

    def setupSpec() {
        fixtureApiClasses = compile('fixture-api-classes', FIXTURE_API_SOURCES, [slf4jLocation()])
        consumerClasses = compile('consumer-classes',
                ['consumer/fixture/FixtureConsumer.java': CONSUMER_SOURCE], [fixtureApiClasses, slf4jLocation()])
    }

    def setup() {
        LogRuntimeTestSupport.resetBinding()
    }

    def cleanup() {
        LogRuntimeTestSupport.resetBinding()
    }

    def "a consumer compiled against the fixture types links its reference, reads the record accessor and sees later updates of its own reference"() {
        given:
        def consumerLoader = new URLClassLoader([consumerClasses.toUri().toURL()] as URL[], getClass().classLoader)
        def consumer = consumerLoader.loadClass('consumer.fixture.FixtureConsumer')

        when:
        def reference = consumer.link(true)
        def enabledAfterLink = consumer.runtimeEnabled()
        consumer.publish(reference, false)
        def enabledAfterDisable = consumer.runtimeEnabled()
        def accessorAfterDisable = consumer.accessorEnabled(reference)
        consumer.publish(reference, true)
        def enabledAfterEnable = consumer.runtimeEnabled()

        then:
        verifyAll {
            LogRuntime.activeConfigSupplier.get().is(reference.get().log())
            enabledAfterLink
            !enabledAfterDisable
            !accessorAfterDisable
            enabledAfterEnable
            consumer.levelName() == 'DEBUG'
        }

        cleanup:
        consumerLoader?.close()
    }

    def "the consumer's annotation members and enum constants name the level type that the current annotation declares"() {
        given:
        def consumerModel = ClassFile.of().parse(Files.readAllBytes(consumerClasses.resolve('consumer/fixture/FixtureConsumer.class')))
        def profile = consumerModel.findAttribute(Attributes.runtimeInvisibleAnnotations()).get().annotations()
                .find { it.className().stringValue() == PROFILE_DESCRIPTOR }

        when:
        def enumConstants = profile.elements()
                .findAll { it.value() instanceof AnnotationValue.OfEnum }
                .collectEntries { [(it.name().stringValue()): it.value().className().stringValue() + it.value().constantName().stringValue()] }
        def currentReturnDescriptors = enumConstants.keySet()
                .collectEntries { [(it): MethodLoggingProfile.getDeclaredMethod(it).returnType.descriptorString()] }

        then:
        verifyAll {
            enumConstants == [entryLevel: LOG_LEVEL_DESCRIPTOR + 'DEBUG', exitLevel: LOG_LEVEL_DESCRIPTOR + 'OFF']
            currentReturnDescriptors == [entryLevel: LOG_LEVEL_DESCRIPTOR, exitLevel: LOG_LEVEL_DESCRIPTOR]
            MethodLoggingProfile.getDeclaredMethod('entryLevel').defaultValue == LogLevel.INFO
            MethodLoggingProfile.getDeclaredMethod('exitLevel').defaultValue == LogLevel.INFO
        }
    }

    def "every public and protected member of #typeName declared by the fixture exists unchanged on the current type"() {
        given:
        def fixtureModel = ClassFile.of().parse(Files.readAllBytes(fixtureApiClasses.resolve(typeName.replace('.', '/') + '.class')))
        def current = Class.forName(typeName)
        def fixtureMembers = fixtureModel.methods()
                .findAll { visible(it.flags().flagsMask()) }
                .collectEntries { [('method ' + it.methodName().stringValue() + it.methodType().stringValue()): it.flags().flagsMask() & (ACC_STATIC | ACC_SYNCHRONIZED)] }
        fixtureMembers += fixtureModel.fields()
                .findAll { visible(it.flags().flagsMask()) }
                .collectEntries { [('field ' + it.fieldName().stringValue() + ':' + it.fieldType().stringValue()): it.flags().flagsMask() & ACC_STATIC] }

        when:
        def currentMembers = currentMemberFlags(current)

        then:
        verifyAll {
            fixtureMembers.isEmpty() == memberless
            fixtureMembers.every { key, flags -> currentMembers[key] == flags }
            current.isEnum() == ((fixtureModel.flags().flagsMask() & ACC_ENUM) != 0)
            current.isAnnotation() == ((fixtureModel.flags().flagsMask() & ACC_ANNOTATION) != 0)
            current.isRecord() == (fixtureModel.superclass().get().asInternalName() == 'java/lang/Record')
        }

        where:
        typeName                                                 || memberless
        'org.libprunus.core.log.runtime.LogLevel'                || false
        'org.libprunus.core.log.runtime.LogRuntimeConfig'        || false
        'org.libprunus.core.config.CoreRuntimeConfig'            || false
        'org.libprunus.core.log.runtime.LogRuntime'              || false
        'org.libprunus.core.log.annotation.LogRegistry'          || true
        'org.libprunus.core.log.annotation.MethodLoggingProfile' || false
    }

    def "alternate logging types are absent and ConfigurationRepository declares no runtime configuration link"() {
        when:
        def present = ['org.libprunus.core.log.level.LogLevel',
                       'org.libprunus.core.log.config.LogRuntimeConfig',
                       'org.libprunus.core.log.config.LiveLogConfig'].findAll {
            try {
                Class.forName(it)
                return true
            } catch (ClassNotFoundException ignored) {
                return false
            }
        }

        then:
        verifyAll {
            present.isEmpty()
            ConfigurationRepository.declaredMethods.every { it.name != 'linkToDataPlane' }
        }
    }

    private static boolean visible(int flags) {
        (flags & (ACC_PUBLIC | ACC_PROTECTED)) != 0 && (flags & ACC_SYNTHETIC) == 0
    }

    private static Map<String, Integer> currentMemberFlags(Class<?> type) {
        def members = [:]
        (type.declaredMethods as List).each {
            members['method ' + it.name + MethodType.methodType(it.returnType, it.parameterTypes).descriptorString()] =
                    it.modifiers & (ACC_STATIC | ACC_SYNCHRONIZED)
        }
        (type.declaredConstructors as List).each {
            members['method <init>' + MethodType.methodType(void, it.parameterTypes).descriptorString()] = 0
        }
        (type.declaredFields as List).each {
            members['field ' + it.name + ':' + it.type.descriptorString()] = it.modifiers & ACC_STATIC
        }
        members
    }

    private Path compile(String directoryName, Map<String, String> sources, List<Path> classpath) {
        def sourceRoot = Files.createDirectories(workDirectory.resolve(directoryName + '-src'))
        def outputRoot = Files.createDirectories(workDirectory.resolve(directoryName))
        def sourceFiles = sources.collect { relative, text ->
            def file = sourceRoot.resolve(relative)
            Files.createDirectories(file.parent)
            Files.writeString(file, text.stripLeading())
            file.toFile()
        }
        def compiler = ToolProvider.systemJavaCompiler
        def fileManager = compiler.getStandardFileManager(null, null, null)
        try {
            def options = ['-proc:none', '-d', outputRoot.toString(), '-classpath', classpath.join(File.pathSeparator)]
            def succeeded = compiler.getTask(null, fileManager, null, options, null,
                    fileManager.getJavaFileObjectsFromFiles(sourceFiles)).call()
            assert succeeded, "fixture compilation failed for ${directoryName}"
        } finally {
            fileManager.close()
        }
        outputRoot
    }

    private static Path slf4jLocation() {
        Path.of(org.slf4j.Logger.protectionDomain.codeSource.location.toURI())
    }
}
