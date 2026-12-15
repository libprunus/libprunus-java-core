package org.libprunus.core.log.runtime

import static org.libprunus.core.log.runtime.fixture.BindingProbeWaitBudget.PROBE_WAIT

import java.nio.file.Path
import java.util.concurrent.TimeUnit
import java.util.function.Supplier
import org.libprunus.core.log.runtime.fixture.BindingServiceConfiguration
import spock.lang.Specification
import spock.lang.TempDir

class LogRuntimeServiceBindingBootstrapIntegrationSpec extends Specification {

    private static final String FAILURE_MESSAGE = "Failed to invoke callsite binding"
    private static final String CONSTRUCTION_FAILURE = "Could not construct binding"

    @TempDir Path probeDirectory

    def setup() {
        LogRuntimeTestSupport.resetBinding()
    }

    def cleanup() {
        LogRuntimeTestSupport.resetBinding()
    }

    def "discovers and publishes the binding from the application classpath in a fresh JVM"() {
        given:
        def probeName = ClasspathBindingProbe.name
        BindingServiceConfiguration.write(probeDirectory, probeName)
        def javaBin = new File(System.getProperty("java.home"), "bin/java").absolutePath
        def classpath = [probeDirectory.toString(), System.getProperty("java.class.path")].join(File.pathSeparator)
        def output = probeDirectory.resolve("probe.log").toFile()

        when:
        def process = new ProcessBuilder(javaBin, "-cp", classpath, probeName)
                .redirectErrorStream(true)
                .redirectOutput(output)
                .start()
        assert process.waitFor(PROBE_WAIT.toMillis(), TimeUnit.MILLISECONDS): "Timed out waiting for ${probeName}"
        def stdout = output.getText("UTF-8")

        then:
        verifyAll {
            process.exitValue() == 0
            stdout.contains("BINDING_INITIALIZED=true")
            stdout.contains("MAX_LENGTH=2048")
            stdout.contains("WHITELISTED_INTEGER=true")
            stdout.contains("WHITELISTED_STRING=false")
        }

        cleanup:
        if (process?.isAlive()) {
            process.destroyForcibly()
            assert process.waitFor(PROBE_WAIT.toMillis(), TimeUnit.MILLISECONDS): "Could not stop ${probeName}"
        }
    }

    def "leaves the published binding and its maximum length intact when the loader has no provider"() {
        given:
        def binding = new ClasspathBindingProbe()
        LogRuntime.initializeBinding(binding)

        when:
        LogRuntime.invokeCallsiteBinding(ClassLoader.platformClassLoader)

        then:
        noExceptionThrown()
        verifyAll {
            LogRuntime.isBindingInitialized()
            LogRuntime.globalConfigBinding().is(binding)
            LogRuntime.getGlobalMaxMessageLength() == binding.maxMessageLength
        }
    }

    def "publishes the first provider without resolving a provider from the next classpath root"() {
        given:
        def firstRoot = probeDirectory.resolve("first")
        def secondRoot = probeDirectory.resolve("second")
        BindingServiceConfiguration.write(firstRoot, ClasspathBindingProbe.name)
        BindingServiceConfiguration.write(secondRoot, NoPublicConstructorProvider.name)
        def classpathRoots = [firstRoot.toUri().toURL(), secondRoot.toUri().toURL()] as URL[]
        def loader = new URLClassLoader(classpathRoots, getClass().classLoader)

        when:
        LogRuntime.invokeCallsiteBinding(loader)

        then:
        noExceptionThrown()
        verifyAll {
            LogRuntime.isBindingInitialized()
            LogRuntime.globalConfigBinding() instanceof ClasspathBindingProbe
            LogRuntime.getGlobalMaxMessageLength() == 2048
        }

        cleanup:
        loader?.close()
    }

    def "wraps discovery failure without a target suffix or binding state changes for #providerName"() {
        given:
        BindingServiceConfiguration.write(probeDirectory, providerName)
        def loader = new URLClassLoader([probeDirectory.toUri().toURL()] as URL[], getClass().classLoader)

        when:
        LogRuntime.invokeCallsiteBinding(loader)

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == FAILURE_MESSAGE
            failure.cause instanceof ServiceConfigurationError
            !LogRuntime.isBindingInitialized()
            LogRuntime.globalConfigBinding().is(AbstractLogConfig.DEFAULT)
            LogRuntime.getGlobalMaxMessageLength() == AbstractLogConfig.DEFAULT.maxMessageLength
        }

        cleanup:
        loader?.close()

        where:
        providerName << ["org.libprunus.test.MissingBindingProvider", NoPublicConstructorProvider.name]
    }

    def "preserves a service configuration I/O failure without a target suffix or binding state changes"() {
        given:
        def readFailure = new IOException("Provider resources unavailable")
        def loader = new ClassLoader(ClassLoader.platformClassLoader) {
            @Override
            Enumeration<URL> getResources(String name) throws IOException {
                throw readFailure
            }
        }

        when:
        LogRuntime.invokeCallsiteBinding(loader)

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == FAILURE_MESSAGE
            failure.cause instanceof ServiceConfigurationError
            failure.cause?.cause?.is(readFailure)
            !LogRuntime.isBindingInitialized()
            LogRuntime.globalConfigBinding().is(AbstractLogConfig.DEFAULT)
            LogRuntime.getGlobalMaxMessageLength() == AbstractLogConfig.DEFAULT.maxMessageLength
        }
    }

    def "names a provider whose constructor throws and preserves the failure without publishing a binding"() {
        given:
        BindingServiceConfiguration.write(probeDirectory, ThrowingConstructorProvider.name)
        def loader = new URLClassLoader([probeDirectory.toUri().toURL()] as URL[], getClass().classLoader)

        when:
        LogRuntime.invokeCallsiteBinding(loader)

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == "${FAILURE_MESSAGE} for target class: [${ThrowingConstructorProvider.name}]"
            failure.cause instanceof ServiceConfigurationError
            failure.cause?.cause instanceof IllegalArgumentException
            failure.cause?.cause?.message == CONSTRUCTION_FAILURE
            !LogRuntime.isBindingInitialized()
            LogRuntime.globalConfigBinding().is(AbstractLogConfig.DEFAULT)
            LogRuntime.getGlobalMaxMessageLength() == AbstractLogConfig.DEFAULT.maxMessageLength
        }

        cleanup:
        loader?.close()
    }

    def "names a provider that fails during binding and leaves the default state intact for #failureType.simpleName"() {
        given:
        BindingServiceConfiguration.write(probeDirectory, providerType.name)
        def loader = new URLClassLoader([probeDirectory.toUri().toURL()] as URL[], getClass().classLoader)

        when:
        LogRuntime.invokeCallsiteBinding(loader)

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == "${FAILURE_MESSAGE} for target class: [${providerType.name}]"
            failureType.isInstance(failure.cause)
            !LogRuntime.isBindingInitialized()
            LogRuntime.globalConfigBinding().is(AbstractLogConfig.DEFAULT)
            LogRuntime.getGlobalMaxMessageLength() == AbstractLogConfig.DEFAULT.maxMessageLength
        }

        cleanup:
        loader?.close()

        where:
        providerType               || failureType
        InvalidLengthProvider      || IllegalArgumentException
        MissingDependencyProvider || NoClassDefFoundError
    }

    def "publishes the provider and leaves the live data-plane supplier intact"() {
        given:
        def disabledConfig = new LogRuntimeConfig(false)
        Supplier<LogRuntimeConfig> dataPlaneSupplier = { disabledConfig }
        LogRuntime.linkToDataPlane(dataPlaneSupplier)
        BindingServiceConfiguration.write(probeDirectory, ClasspathBindingProbe.name)
        def loader = new URLClassLoader([probeDirectory.toUri().toURL()] as URL[], getClass().classLoader)

        when:
        LogRuntime.invokeCallsiteBinding(loader)

        then:
        verifyAll {
            LogRuntime.globalConfigBinding() instanceof ClasspathBindingProbe
            !LogRuntime.isEnabled()
            LogRuntime.activeConfigSupplier.is(dataPlaneSupplier)
        }

        cleanup:
        loader?.close()
    }

    public static final class NoPublicConstructorProvider extends AbstractLogConfig {
        private NoPublicConstructorProvider() {}

        @Override int getMaxMessageLength() { return 2048 }
        @Override boolean isWhitelisted(Class<?> type) { return false }
    }

    public static final class ThrowingConstructorProvider extends AbstractLogConfig {
        public ThrowingConstructorProvider() {
            throw new IllegalArgumentException(CONSTRUCTION_FAILURE)
        }

        @Override int getMaxMessageLength() { return 2048 }
        @Override boolean isWhitelisted(Class<?> type) { return false }
    }

    public static final class InvalidLengthProvider extends AbstractLogConfig {
        @Override int getMaxMessageLength() { return 0 }
        @Override boolean isWhitelisted(Class<?> type) { return false }
    }

    public static final class MissingDependencyProvider extends AbstractLogConfig {
        @Override int getMaxMessageLength() { throw new NoClassDefFoundError("Binding dependency unavailable") }
        @Override boolean isWhitelisted(Class<?> type) { return false }
    }
}
