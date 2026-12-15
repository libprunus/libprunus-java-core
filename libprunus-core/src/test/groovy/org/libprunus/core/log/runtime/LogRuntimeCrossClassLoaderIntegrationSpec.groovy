package org.libprunus.core.log.runtime

import java.nio.file.Path
import org.libprunus.core.log.runtime.fixture.BindingServiceConfiguration
import spock.lang.Specification
import spock.lang.TempDir

class LogRuntimeCrossClassLoaderIntegrationSpec extends Specification {

    @TempDir
    Path tempRoot

    def setup() {
        LogRuntimeTestSupport.resetBinding()
    }

    def cleanup() {
        LogRuntimeTestSupport.resetBinding()
    }

    def "discovers a distinct provider in a second classloader while preserving the first binding"() {
        given:
        def firstTreeDir = tempRoot.resolve("tree-one")
        def secondTreeDir = tempRoot.resolve("tree-two")
        BindingServiceConfiguration.write(firstTreeDir, ClasspathBindingProbe.name)
        BindingServiceConfiguration.write(secondTreeDir, SecondTreeProvider.name)

        def parent = getClass().classLoader
        def firstTree = new URLClassLoader([firstTreeDir.toUri().toURL()] as URL[], parent)
        def secondTree = new URLClassLoader([secondTreeDir.toUri().toURL()] as URL[], parent)

        LogRuntime.invokeCallsiteBinding(firstTree)
        def firstBinding = LogRuntime.globalConfigBinding()
        assert firstBinding instanceof ClasspathBindingProbe

        when:
        LogRuntime.invokeCallsiteBinding(secondTree)

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == "Failed to invoke callsite binding for target class: [${SecondTreeProvider.name}]"
            failure.cause instanceof IllegalStateException
            failure.cause?.message == "LogRuntime binding has already been initialized"
            LogRuntime.isBindingInitialized()
            LogRuntime.globalConfigBinding().is(firstBinding)
            LogRuntime.getGlobalMaxMessageLength() == firstBinding.maxMessageLength
        }

        cleanup:
        firstTree?.close()
        secondTree?.close()
    }

    public static final class SecondTreeProvider extends AbstractLogConfig {
        @Override int getMaxMessageLength() { return 1024 }
        @Override boolean isWhitelisted(Class<?> type) { return type == String.class }
    }
}
