package org.libprunus.spring.ai

import static org.libprunus.spring.ai.fixture.ModelHostFixture.BUDGET_MILLIS

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.ThrowableProxyUtil
import ch.qos.logback.core.AppenderBase
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.function.Supplier
import org.libprunus.ai.catalog.ModelRegistration
import org.libprunus.ai.client.CloseOutcome
import org.libprunus.ai.client.ModelClient
import org.libprunus.ai.client.Preparation
import org.libprunus.ai.identity.CredentialSourceId
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.routing.EndpointRegistration
import org.libprunus.core.credential.CredentialSource
import org.libprunus.spring.ai.fixture.ModelHostFixture
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.context.annotation.ImportCandidates
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import spock.lang.Specification

class ModelSpringAssemblyIntegrationSpec extends Specification {
    private static final String ENDPOINT_BEAN = 'rankEndpoint'
    private static final String MODEL_BEAN = 'rankModel'
    private static final String SOURCE_BEAN = 'rankSource'
    private static final String SYNTHETIC_MARKER = 'synthetic-marker-5f3a'
    private static final String UNRESOLVED_REFERENCE = 'no-such-registration'
    private static final String ENV_PROPERTY = 'libprunus.test.synthetic'

    private final List<AutoCloseable> fixtures = []

    def cleanup() {
        Throwable first = null
        fixtures.reverse().each {
            try {
                it.close()
            } catch (Throwable failure) {
                if (first == null) {
                    first = failure
                } else {
                    first.addSuppressed(failure)
                }
            }
        }
        if (first != null) {
            throw first
        }
    }

    def 'the discovery imports list the model auto-configuration'() {
        expect:
        discovered { it == ModelAiAutoConfiguration.name }.size() == 1
    }

    def 'an absent opt-in creates no model client'() {
        expect:
        runner().run { context ->
            assert context.startupFailure == null
            assert context.getBeansOfType(ModelClient).isEmpty()
            assert !context.containsBean('managedModelClient')
        }
    }

    def 'an explicit false opt-in creates no model client'() {
        expect:
        runner().withPropertyValues('libprunus.ai.enabled=false').run { context ->
            assert context.startupFailure == null
            assert context.getBeansOfType(ModelClient).isEmpty()
            assert !context.containsBean('managedModelClient')
        }
    }

    def 'an enabled context without the AI classes backs off'() {
        expect:
        enabled().withClassLoader(new FilteredClassLoader(ModelClient)).run { context ->
            assert context.startupFailure == null
            assert !context.containsBean('managedModelClient')
            assert !context.containsBean('modelClient')
        }
    }

    def 'an enabled context requires the model assembly builder'() {
        expect:
        enabled().run { context ->
            assert context.startupFailure != null
            assert context.startupFailure.mostSpecificCause.message.contains(ModelClient.Builder.name)
        }
    }

    def 'an enabled context rejects a builder missing required deployment ports'() {
        expect:
        enabled().withBean(ModelClient.Builder, { ModelClient.builder() } as Supplier).run { context ->
            assert context.startupFailure != null
            assert context.startupFailure.mostSpecificCause.message == 'Instruction manifest is required'
        }
    }

    def 'an enabled context refuses actuator value disclosure for #property'() {
        expect:
        enabled().withPropertyValues(property + '=always').run { context ->
            assert context.startupFailure != null
            assert context.startupFailure.mostSpecificCause.message == property + ' must be never'
        }

        where:
        property << ['management.endpoint.env.show-values', 'management.endpoint.configprops.show-values']
    }

    def 'a host client works without a builder and is left running by the context'() {
        given:
        def host = fixture(ModelHostFixture.Reply.ANSWERED)
        def hostClient = host.completeBuilder().build()
        def contextClient = null

        when:
        enabled().withBean(ModelClient, { hostClient } as Supplier).run { context ->
            assert context.startupFailure == null
            contextClient = context.getBean(ModelClient)
            assert !context.containsBean('managedModelClient')
        }

        then:
        verifyAll {
            contextClient.is(hostClient)
            !hostClient.isTerminated()
        }

        cleanup:
        hostClient.shutdown()
        hostClient.awaitTermination(Duration.ofMillis(BUDGET_MILLIS))
    }

    def 'the configured exchange capacity reaches the shared builder'() {
        given:
        def host = fixture(ModelHostFixture.Reply.ANSWERED)

        expect:
        configured(host, ['libprunus.ai.maximum-concurrent-exchanges=2']).run { context ->
            assert context.startupFailure == null
            assert context.getBeansOfType(ModelClient).size() == 1
        }
        configured(host, []).run { context ->
            assert context.startupFailure != null
            assert context.startupFailure.mostSpecificCause.message.toLowerCase().contains('exchange capacity')
        }
    }

    def 'the configured frozen request limit reaches the shared builder'() {
        given:
        def host = fixture(ModelHostFixture.Reply.ANSWERED)
        def preparation = null

        when:
        configured(host, ['libprunus.ai.maximum-concurrent-exchanges=1'] + limit).run { context ->
            assert context.startupFailure == null
            preparation = host.prepare(context.getBean(ModelClient), 'query')
        }

        then:
        (preparation instanceof Preparation.Prepared) == prepared
        (preparation instanceof Preparation.Refused) != prepared

        where:
        limit                                  || prepared
        []                                     || true
        ['libprunus.ai.frozen-request-bytes=8'] || false
    }

    def 'an unusable reference fails assembly before any client is exposed: #property'() {
        given:
        def host = fixture(ModelHostFixture.Reply.ANSWERED)
        def source = Stub(CredentialSource)

        when:
        def failure = null
        configured(host, ['libprunus.ai.maximum-concurrent-exchanges=1', property + '=' + value])
            .withBean(SOURCE_BEAN, CredentialSource, { source } as Supplier)
            .run { context -> failure = context.startupFailure }

        then:
        verifyAll {
            failure != null
            failure.mostSpecificCause.message == message
            !failure.mostSpecificCause.message.contains(UNRESOLVED_REFERENCE)
            host.peer.requests().isEmpty()
        }

        where:
        property                                  | value                || message
        'libprunus.ai.endpoints[0]'               | UNRESOLVED_REFERENCE || 'libprunus.ai.endpoints has no usable registered value'
        'libprunus.ai.endpoints[0]'               | MODEL_BEAN           || 'libprunus.ai.endpoints has no usable registered value'
        'libprunus.ai.models[0]'                  | UNRESOLVED_REFERENCE || 'libprunus.ai.models has no usable registered value'
        'libprunus.ai.models[0]'                  | ENDPOINT_BEAN        || 'libprunus.ai.models has no usable registered value'
        'libprunus.ai.credential-sources.primary' | UNRESOLVED_REFERENCE || 'libprunus.ai.credential-sources has no usable registered value'
        'libprunus.ai.credential-sources.primary' | MODEL_BEAN           || 'libprunus.ai.credential-sources has no usable registered value'
        'libprunus.ai.stop-timeout'               | '0s'                 || 'libprunus.ai.stop-timeout must be positive'
    }

    def 'a plaintext secret in place of a reference is refused without being echoed'() {
        given:
        def host = fixture(ModelHostFixture.Reply.ANSWERED)
        def failure = null

        when:
        configured(host, ['libprunus.ai.maximum-concurrent-exchanges=1', 'libprunus.ai.credential-sources.primary=' + SYNTHETIC_MARKER])
            .run { context -> failure = context.startupFailure }

        then:
        verifyAll {
            failure != null
            !failure.toString().contains(SYNTHETIC_MARKER)
            !failure.mostSpecificCause.message.contains(SYNTHETIC_MARKER)
            host.peer.requests().isEmpty()
        }
    }

    def 'a model listed twice fails assembly before any client is exposed'() {
        given:
        def host = fixture(ModelHostFixture.Reply.ANSWERED)
        def failure = null

        when:
        configured(host, ['libprunus.ai.maximum-concurrent-exchanges=1', 'libprunus.ai.models[1]=' + MODEL_BEAN])
            .run { context -> failure = context.startupFailure }

        then:
        verifyAll {
            failure != null
            failure.mostSpecificCause.message == 'Current model must be unique'
            host.peer.requests().isEmpty()
        }
    }

    def 'an endpoint already registered by the host builder conflicts with its configured reference'() {
        given:
        def host = fixture(ModelHostFixture.Reply.ANSWERED)
        def failure = null

        when:
        runner(host) { it.hostBuilder().endpoint(host.endpoint) }
            .withPropertyValues('libprunus.ai.enabled=true', 'libprunus.ai.maximum-concurrent-exchanges=1',
                'libprunus.ai.endpoints[0]=' + ENDPOINT_BEAN, 'libprunus.ai.models[0]=' + MODEL_BEAN)
            .run { context -> failure = context.startupFailure }

        then:
        verifyAll {
            failure != null
            failure.mostSpecificCause.message == 'Registration must be unique'
            host.peer.requests().isEmpty()
        }
    }

    def 'a credential source already registered by the host builder conflicts with its configured reference'() {
        given:
        def host = fixture(ModelHostFixture.Reply.ANSWERED)
        def source = Stub(CredentialSource)
        def failure = null

        when:
        runner(host) { it.hostBuilder().credentialSource(new CredentialSourceId('primary'), source) }
            .withPropertyValues('libprunus.ai.enabled=true', 'libprunus.ai.maximum-concurrent-exchanges=1',
                'libprunus.ai.endpoints[0]=' + ENDPOINT_BEAN, 'libprunus.ai.models[0]=' + MODEL_BEAN,
                'libprunus.ai.credential-sources.primary=' + SOURCE_BEAN)
            .withBean(SOURCE_BEAN, CredentialSource, { source } as Supplier)
            .run { context -> failure = context.startupFailure }

        then:
        verifyAll {
            failure != null
            failure.mostSpecificCause.message == 'Registration must be unique'
            host.peer.requests().isEmpty()
        }
    }

    def 'a configured credential source reference resolves to a registered host source and exposes one client'() {
        given:
        def host = fixture(ModelHostFixture.Reply.ANSWERED)
        def source = Stub(CredentialSource)

        expect:
        configured(host, ['libprunus.ai.maximum-concurrent-exchanges=1', 'libprunus.ai.credential-sources.primary=' + SOURCE_BEAN])
            .withBean(SOURCE_BEAN, CredentialSource, { source } as Supplier)
            .run { context ->
                assert context.startupFailure == null
                assert context.getBeansOfType(ModelClient).size() == 1
            }
    }

    def 'a managed send emits transport diagnostics, exposes no marker and drains on close'() {
        given:
        def host = fixture(ModelHostFixture.Reply.ANSWERED)
        Logger apache = (Logger) LoggerFactory.getLogger('org.apache.hc.client5.http')
        def previousLevel = apache.level
        apache.level = ch.qos.logback.classic.Level.DEBUG
        def capture = new CapturedEvents()
        capture.context = apache.loggerContext
        capture.start()
        apache.addAppender(capture)
        def client = null
        def outcome = null
        def environment = null
        def configuration = null

        when:
        actuator(configured(host, ['libprunus.ai.maximum-concurrent-exchanges=1', ENV_PROPERTY + '=' + SYNTHETIC_MARKER]))
            .run { context ->
                assert context.startupFailure == null
                client = context.getBean(ModelClient)
                outcome = host.send(client, SYNTHETIC_MARKER).outcome()
                environment = context.getBean('environmentEndpoint').environment(null)
                configuration = context.getBean('configurationPropertiesReportEndpoint').configurationProperties()
            }

        then:
        def diagnosticsPresent = capture.events.any { it.loggerName.startsWith('org.apache.hc.client5.http.') }
        def markerInEvents = capture.events.any { capture.render(it).contains(SYNTHETIC_MARKER) }
        def environmentKeys = environment.propertySources.collectMany { it.properties.keySet() }
        verifyAll {
            outcome instanceof CallOutcome.Answered
            host.peer.requests()*.path() == ['/v1/rerank']
            diagnosticsPresent
            !markerInEvents
            environmentKeys.contains(ENV_PROPERTY)
            !environment.toString().contains(SYNTHETIC_MARKER)
            !configuration.contexts.isEmpty()
            !configuration.toString().contains(SYNTHETIC_MARKER)
            client.isTerminated()
        }

        cleanup:
        apache.detachAppender(capture)
        apache.level = previousLevel
        capture.stop()
    }

    def 'the managed shutdown reports an incomplete drain when the stop timeout expires with an exchange in flight'() {
        given:
        def host = fixture(ModelHostFixture.Reply.HELD)
        def executor = Executors.newSingleThreadExecutor()
        def failure = null
        def completed = null
        def drained = null

        when:
        configured(host, ['libprunus.ai.maximum-concurrent-exchanges=1', 'libprunus.ai.stop-timeout=100ms']).run { context ->
            def client = context.getBean(ModelClient)
            def sending = executor.submit({ host.send(client, 'query') } as Callable)
            host.gate.awaitReached()
            try {
                context.getBean(ModelAiAutoConfiguration.ManagedClient).destroy()
            } catch (IllegalStateException expired) {
                failure = expired
            } finally {
                host.gate.open()
            }
            completed = sending.get(BUDGET_MILLIS, TimeUnit.MILLISECONDS).outcome()
            drained = client.awaitTermination(Duration.ofMillis(BUDGET_MILLIS))
        }

        then:
        verifyAll {
            failure != null
            failure.message == 'Model client did not drain within libprunus.ai.stop-timeout'
            completed instanceof CallOutcome.Answered
            drained == CloseOutcome.TERMINATED
        }

        cleanup:
        executor.shutdownNow()
    }

    def 'an interrupted managed shutdown restores the interrupt flag, rethrows the interruption and lets the client drain once released'() {
        given:
        def host = fixture(ModelHostFixture.Reply.HELD)
        def executor = Executors.newFixedThreadPool(2)
        def interruption = null
        def restored = null
        def drained = null

        when:
        configured(host, ['libprunus.ai.maximum-concurrent-exchanges=1']).run { context ->
            def client = context.getBean(ModelClient)
            def managed = context.getBean(ModelAiAutoConfiguration.ManagedClient)
            def sending = executor.submit({ host.send(client, 'query') } as Callable)
            host.gate.awaitReached()
            def closing = executor.submit({
                Thread.currentThread().interrupt()
                try {
                    managed.destroy()
                    return null
                } catch (InterruptedException interrupted) {
                    return [interrupted, Thread.currentThread().isInterrupted()]
                }
            } as Callable)
            (interruption, restored) = closing.get(BUDGET_MILLIS, TimeUnit.MILLISECONDS) ?: [null, null]
            host.gate.open()
            sending.get(BUDGET_MILLIS, TimeUnit.MILLISECONDS)
            drained = client.awaitTermination(Duration.ofMillis(BUDGET_MILLIS))
        }

        then:
        verifyAll {
            interruption instanceof InterruptedException
            restored == true
            drained == CloseOutcome.TERMINATED
        }

        cleanup:
        executor.shutdownNow()
    }

    private ModelHostFixture fixture(ModelHostFixture.Reply reply) {
        def host = new ModelHostFixture(reply)
        fixtures.add(host)
        host
    }

    private static List<Class> discovered(Closure<Boolean> selection) {
        ImportCandidates.load(AutoConfiguration, ModelSpringAssemblyIntegrationSpec.classLoader)
            .collect { it }
            .findAll { selection(it) }
            .collect { Class.forName(it as String) }
    }

    private static ApplicationContextRunner runner() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of((discovered { it == ModelAiAutoConfiguration.name }) as Class[]))
    }

    private static ApplicationContextRunner runner(ModelHostFixture host, Closure<ModelClient.Builder> builder) {
        runner()
            .withBean(ModelClient.Builder, { builder(host) } as Supplier)
            .withBean(ENDPOINT_BEAN, EndpointRegistration, { host.endpoint } as Supplier)
            .withBean(MODEL_BEAN, ModelRegistration, { host.model } as Supplier)
    }

    private static ApplicationContextRunner enabled() {
        runner().withPropertyValues('libprunus.ai.enabled=true')
    }

    private static ApplicationContextRunner configured(ModelHostFixture host, List<String> properties) {
        runner(host) { it.hostBuilder() }
            .withPropertyValues(['libprunus.ai.enabled=true', 'libprunus.ai.endpoints[0]=' + ENDPOINT_BEAN,
                'libprunus.ai.models[0]=' + MODEL_BEAN] + properties as String[])
    }

    private static ApplicationContextRunner actuator(ApplicationContextRunner base) {
        def endpointConfigurations = discovered {
            it.endsWith('.EndpointAutoConfiguration') ||
                it.endsWith('.EnvironmentEndpointAutoConfiguration') ||
                it.endsWith('.ConfigurationPropertiesReportEndpointAutoConfiguration')
        }
        base.withConfiguration(AutoConfigurations.of(endpointConfigurations as Class[]))
            .withPropertyValues('management.endpoints.web.exposure.include=env,configprops')
    }

    private static final class CapturedEvents extends AppenderBase<ILoggingEvent> {
        final Queue<ILoggingEvent> events = new ConcurrentLinkedQueue<>()

        @Override
        protected void append(ILoggingEvent event) {
            event.prepareForDeferredProcessing()
            events.add(event)
        }

        static String render(ILoggingEvent event) {
            [event.formattedMessage, event.argumentArray?.toList(), event.keyValuePairs, event.mdcPropertyMap,
             event.throwableProxy == null ? '' : ThrowableProxyUtil.asString(event.throwableProxy)].toString()
        }
    }
}
