package org.libprunus.ai.client

import static java.util.concurrent.TimeUnit.NANOSECONDS
import static org.libprunus.ai.catalog.fixture.CatalogTestData.ENDPOINT
import static org.libprunus.ai.client.fixture.ClientWindow.WAIT
import static org.libprunus.ai.credential.fixture.PublicationTestBarrier.awaitResult
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotRegistration

import java.nio.file.Path
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import org.libprunus.ai.catalog.*
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.protocol.*
import org.libprunus.core.credential.CredentialSource
import spock.lang.AutoCleanup
import spock.lang.Specification
import spock.lang.TempDir

class ModelClasspathIntegrationSpec extends Specification {
    @AutoCleanup StandaloneCalls host = new StandaloneCalls()
    @TempDir Path directory

    def 'builder refuses #scenario during service discovery before transport opening or peer traffic'() {
        given:
        def service = 'META-INF/services/' + ProtocolTransportFactory.name
        def entries = directory.resolve('providers').toFile()
        entries.text = scenario.types.collect { it.name }.join('\n')
        def thread = Thread.currentThread()
        def original = thread.contextClassLoader
        def loader = new ServiceResources(original, service, entries.toURI().toURL(), scenario == Scenario.MISSING)
        def builder = host.builder()
        thread.contextClassLoader = loader

        when:
        host.open(builder)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == scenario.message
            host.peer.requests().empty
        }

        cleanup:
        thread.contextClassLoader = original

        where:
        scenario << Scenario.values()
    }

    def 'a compiled protocol artifact that differs from its registration prevents client publication and sends nothing'() {
        given:
        def artifact = new AdapterIdentity(new AdapterName('different-adapter'), host.artifact.version())
        def builder = host.builder(artifact: artifact)

        when:
        host.open(builder)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Compiled protocol artifact does not match'
        host.peer.requests().empty
    }

    def 'a failed HTTP open leaves both registered sources unused and shuts down the scheduler once'() {
        given:
        def source = Mock(CredentialSource)
        def builder = host.builder(secondPeer: host.peer, credentials: source).slotRegistration(ENDPOINT, slotRegistration())
        def entries = directory.resolve('providers').toFile()
        entries.text = ObservedOpen.name + '\n'
        def thread = Thread.currentThread()
        def original = thread.contextClassLoader
        def loader = new ServiceResources(original, 'META-INF/services/' + ProtocolTransportFactory.name,
            entries.toURI().toURL(), false)
        thread.contextClassLoader = loader

        when:
        host.open(builder)

        then:
        def failure = thrown(IllegalArgumentException)
        0 * source._
        def sources = loader.configuration.endpoints().collectEntries { endpoint ->
            [(endpoint.registration().destination().endpoint()): endpoint.credentials().orElseThrow()]
        }
        verifyAll {
            failure.message == 'Exclusive endpoint requires verified registration'
            sources.keySet() == Set.of(ENDPOINT, host.secondEndpoint)
            sources.values().every { it.is(source) }
            loader.scheduler.isShutdown()
            host.clients.empty
            host.peer.requests().empty
        }
        // The factory's orderly shutdown leaves the delayed task queued. A second shutdownNow would drain it.
        loader.scheduler.shutdownNow() == [loader.delayed]

        cleanup:
        thread.contextClassLoader = original
        loader?.delayed?.cancel(false)
        if (loader?.scheduler != null) {
            if (!loader.scheduler.isTerminated()) {
                loader.scheduler.shutdownNow()
            }
            assert loader.scheduler.awaitTermination(WAIT.toNanos(), NANOSECONDS): 'Transport scheduler did not terminate'
        }
    }

    def 'a published client registers the same source for both endpoints and shuts down without borrowing credentials'() {
        given:
        def source = Mock(CredentialSource)
        def builder = host.builder(secondPeer: host.peer, credentials: source)

        when:
        def client = host.open(builder)
        def configuration = client.@transport.configuration()
        def registered = configuration.endpoints().collect { endpoint ->
            endpoint.credentials().orElseThrow().is(source)
        }
        client.shutdown()
        def terminated = client.awaitTermination(WAIT) == org.libprunus.ai.client.CloseOutcome.TERMINATED

        then:
        0 * source.useOnce(_, _)
        verifyAll {
            registered == [true, true]
            terminated
            host.peer.requests().empty
        }
    }

    static enum Scenario {
        MISSING([], 'Transport provider is missing'),
        AMBIGUOUS([WrongName, WrongVersion], 'Transport provider is ambiguous'),
        WRONG_NAME([WrongName], 'Transport artifact does not match'),
        WRONG_VERSION([WrongVersion], 'Transport artifact does not match')

        final List<Class<?>> types
        final String message

        Scenario(List<Class<?>> types, String message) {
            this.types = types
            this.message = message
        }
    }

    private static final class ServiceResources extends ClassLoader {
        private final String service
        private final URL replacement
        private final boolean missing
        TransportConfiguration configuration
        ScheduledExecutorService scheduler
        ScheduledFuture<?> delayed

        ServiceResources(ClassLoader parent, String service, URL replacement, boolean missing) {
            super(parent)
            this.service = service
            this.replacement = replacement
            this.missing = missing
        }

        @Override
        Enumeration<URL> getResources(String name) {
            name == service ? Collections.enumeration(missing ? [] : [replacement]) : super.getResources(name)
        }
    }

    static final class ObservedOpen implements ProtocolTransportFactory {
        AdapterIdentity artifact() {
            ClientArtifacts.TRANSPORT
        }

        ProtocolTransport open(TransportConfiguration configuration) {
            def loader = (ServiceResources) Thread.currentThread().contextClassLoader
            loader.configuration = configuration
            loader.scheduler = configuration.scheduler()
            ProtocolTransportFactory delegate
            try {
                delegate = ServiceLoader.load(ProtocolTransportFactory, loader.parent).findFirst().orElseThrow()
                awaitResult(loader.scheduler.submit({} as Runnable), 'transport assembly scheduler')
                loader.delayed = loader.scheduler.schedule({} as Runnable, Long.MAX_VALUE, NANOSECONDS)
            } catch (Throwable failure) {
                TransportAssembly.closeInputs(configuration)
                throw failure
            }
            delegate.open(configuration)
        }
    }

    static final class WrongName implements ProtocolTransportFactory {
        AdapterIdentity artifact() {
            new AdapterIdentity(new AdapterName('other-transport'), ClientArtifacts.TRANSPORT.version())
        }

        ProtocolTransport open(TransportConfiguration configuration) {
            try {
                throw new AssertionError('Mismatched factory was opened')
            } finally {
                TransportAssembly.closeInputs(configuration)
            }
        }
    }

    static final class WrongVersion implements ProtocolTransportFactory {
        AdapterIdentity artifact() {
            new AdapterIdentity(ClientArtifacts.TRANSPORT.name(), new AdapterVersion('different-version'))
        }

        ProtocolTransport open(TransportConfiguration configuration) {
            try {
                throw new AssertionError('Mismatched factory was opened')
            } finally {
                TransportAssembly.closeInputs(configuration)
            }
        }
    }
}
