package org.libprunus.spring.config

import java.nio.file.Files
import java.nio.file.Path
import org.libprunus.core.config.ConfigurationRepository
import org.libprunus.core.config.CoreRuntimeConfig
import org.libprunus.core.log.runtime.AbstractLogConfig
import org.libprunus.core.log.runtime.LogRuntime
import org.libprunus.core.log.runtime.LogRuntimeConfig
import org.springframework.core.io.DefaultResourceLoader
import org.springframework.core.io.ResourceLoader
import spock.lang.Specification
import spock.lang.TempDir

class CoreRuntimeConfigAutoConfigurationSpec extends Specification {

    @TempDir
    Path tempDir

    private final CoreRuntimeConfigAutoConfiguration autoConfiguration =
            new CoreRuntimeConfigAutoConfiguration(new DefaultResourceLoader())

    def "materializes runtime config from properties on every call"() {
        given: "a properties object"
        def properties = new CoreRuntimeProperties()
        properties.log = new LogRuntimeConfig(false)

        when: "runtime config is requested twice"
        def first = autoConfiguration.coreRuntimeConfig(properties)
        def second = autoConfiguration.coreRuntimeConfig(properties)

        then: "each call returns a distinct snapshot carrying the configured value"
        !first.is(second)
        first == second
        !first.log().enabled()
    }

    def "wraps the supplied runtime config in a repository without altering it"() {
        given: "a runtime config"
        def runtimeConfig = new CoreRuntimeConfig(new LogRuntimeConfig(true))

        when: "a repository is created"
        ConfigurationRepository repository = autoConfiguration.configurationRepository(runtimeConfig)

        then: "the repository exposes the same snapshot instance"
        repository.getGlobalSnapshot().is(runtimeConfig)
    }

    def "afterPropertiesSet refuses a missing class loader when binding is uninitialized"() {
        given:
        resetBindingState()
        def resourceLoader = Mock(ResourceLoader) {
            1 * getClassLoader() >> null
        }
        def configuration = new CoreRuntimeConfigAutoConfiguration(resourceLoader)

        when:
        configuration.afterPropertiesSet()

        then:
        0 * resourceLoader._
        def failure = thrown(NullPointerException)
        verifyAll {
            failure.message == 'ResourceLoader must provide a ClassLoader'
            !LogRuntime.isBindingInitialized()
        }

        cleanup:
        resetBindingState()
    }

    def "afterPropertiesSet accepts a missing class loader when binding is initialized"() {
        given:
        resetBindingState()
        LogRuntime.initializeBinding(AbstractLogConfig.DEFAULT)
        def resourceLoader = Stub(ResourceLoader) {
            getClassLoader() >> null
        }
        def configuration = new CoreRuntimeConfigAutoConfiguration(resourceLoader)

        when:
        configuration.afterPropertiesSet()

        then:
        noExceptionThrown()
        LogRuntime.isBindingInitialized()

        cleanup:
        resetBindingState()
    }

    def "afterPropertiesSet leaves the uninitialized binding state intact when no provider is visible"() {
        given:
        resetBindingState()
        def resourceLoader = new DefaultResourceLoader(ClassLoader.getPlatformClassLoader())
        def configuration = new CoreRuntimeConfigAutoConfiguration(resourceLoader)

        when:
        configuration.afterPropertiesSet()

        then:
        noExceptionThrown()
        verifyAll {
            !LogRuntime.isBindingInitialized()
            LogRuntime.boundConfig.is(AbstractLogConfig.DEFAULT)
            LogRuntime.getGlobalMaxMessageLength() == AbstractLogConfig.DEFAULT.maxMessageLength
        }

        cleanup:
        resetBindingState()
    }

    def "afterPropertiesSet skips provider construction when the first context has already published its binding"() {
        given:
        resetBindingState()
        def serviceDirectory = Files.createDirectories(tempDir.resolve("META-INF/services"))
        Files.writeString(serviceDirectory.resolve(AbstractLogConfig.name), BindingProvider.name + "\n")
        BindingProvider.constructionCount = 0
        def loader = new URLClassLoader([tempDir.toUri().toURL()] as URL[], getClass().classLoader)
        def guardedAutoConfiguration = new CoreRuntimeConfigAutoConfiguration(new DefaultResourceLoader(loader))
        guardedAutoConfiguration.afterPropertiesSet()
        assert BindingProvider.constructionCount == 1
        def firstBinding = LogRuntime.boundConfig
        assert firstBinding instanceof BindingProvider

        when:
        guardedAutoConfiguration.afterPropertiesSet()

        then:
        noExceptionThrown()
        verifyAll {
            BindingProvider.constructionCount == 1
            LogRuntime.isBindingInitialized()
            LogRuntime.boundConfig.is(firstBinding)
        }

        cleanup:
        loader?.close()
        resetBindingState()
    }

    // Spring's test classpath has no access to core's LogRuntimeTestSupport; mirror its reset of the
    // JVM-global binding so this spec neither depends on nor leaks that once-only state.
    private static void resetBindingState() {
        LogRuntime.boundConfig = AbstractLogConfig.DEFAULT
        LogRuntime.boundMaxMessageLength = AbstractLogConfig.DEFAULT.maxMessageLength
        LogRuntime.bindingInitialized = false
    }

    public static final class BindingProvider extends AbstractLogConfig {
        static volatile int constructionCount = 0

        public BindingProvider() {
            constructionCount++
        }

        @Override int getMaxMessageLength() { return 512 }
        @Override boolean isWhitelisted(Class<?> type) { return false }
    }
}
