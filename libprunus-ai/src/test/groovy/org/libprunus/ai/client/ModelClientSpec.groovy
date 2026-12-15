package org.libprunus.ai.client

import static org.libprunus.ai.catalog.fixture.CatalogTestData.identity
import static org.libprunus.ai.protocol.fixture.ProtocolTestData.model

import org.libprunus.ai.catalog.AdapterIdentity
import org.libprunus.ai.client.fixture.ClientWindow
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.identity.ProtocolId
import org.libprunus.ai.protocol.ProtocolPlan
import org.libprunus.ai.protocol.ProtocolProvider
import org.libprunus.ai.protocol.ProtocolRegistration
import org.libprunus.ai.protocol.PublishedProtocolProvider
import org.libprunus.core.bytes.Bytes
import spock.lang.AutoCleanup
import spock.lang.Specification

class ModelClientSpec extends Specification {
    private enum Registration { UNPUBLISHED, EMPTY, REPEATED, EXISTING }

    @AutoCleanup StandaloneCalls host = new StandaloneCalls()

    def 'the client reports termination once shutdown releases both transport and observation workers'() {
        given:
        def client = host.client()
        assert !client.isTerminated()

        when:
        client.shutdown()
        def terminated = client.awaitTermination(ClientWindow.WAIT) == org.libprunus.ai.client.CloseOutcome.TERMINATED

        then:
        verifyAll {
            terminated
            client.isTerminated()
            host.peer.requests().empty
        }
    }

    def 'a second current revision cannot replace the current model or publish another registration'() {
        given:
        def builder = host.builder()
        def replacement = model(identity: identity(host.identity.key().text(), 'neighbor'))

        when:
        builder.model(replacement)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Current model must be unique'
        host.registrations.empty
        host.peer.requests().empty
    }

    def 'an invalid protocol advertisement fails before the compiler can use it'() {
        given:
        def builder = host.builder()
        ProtocolProvider provider = switch (advertisement) {
            case Registration.UNPUBLISHED -> new CompilerBoundary([new ProtocolId('separate')])
            case Registration.EMPTY -> new PublishedBoundary([], host.artifact)
            case Registration.REPEATED -> new PublishedBoundary([new ProtocolId('separate')] * 2, host.artifact)
            case Registration.EXISTING -> new PublishedBoundary([host.protocol], host.artifact)
        }

        when:
        builder.protocol(provider)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        host.registrations.empty
        host.peer.requests().empty

        where:
        advertisement            || message
        Registration.UNPUBLISHED || 'Protocol artifact identity is required'
        Registration.EMPTY       || 'Protocol registration is invalid'
        Registration.REPEATED    || 'Protocol registration is invalid'
        Registration.EXISTING    || 'Protocol registration is invalid'
    }

    def 'the maximum frozen request budget has a representation ceiling'() {
        given:
        def builder = host.builder().frozenRequestBytes(Bytes.MAXIMUM_SIZE)

        when:
        builder.frozenRequestBytes(Bytes.MAXIMUM_SIZE + 1)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Frozen request exceeds representation limit'
        host.registrations.empty
        host.peer.requests().empty
    }

    private static class CompilerBoundary implements ProtocolProvider {
        private final List<ProtocolId> advertised

        CompilerBoundary(List<ProtocolId> advertised) { this.advertised = advertised }

        List<ProtocolId> protocols() { advertised }

        ProtocolPlan compile(ProtocolRegistration registration) {
            throw new AssertionError('Refused protocol reached compilation')
        }
    }

    private static final class PublishedBoundary extends CompilerBoundary implements PublishedProtocolProvider {
        private final AdapterIdentity identity

        PublishedBoundary(List<ProtocolId> advertised, AdapterIdentity identity) {
            super(advertised)
            this.identity = identity
        }

        AdapterIdentity artifact() { identity }
    }
}
