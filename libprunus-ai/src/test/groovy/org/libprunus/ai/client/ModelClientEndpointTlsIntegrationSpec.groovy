package org.libprunus.ai.client

import static org.libprunus.ai.catalog.fixture.CatalogTestData.ENDPOINT

import org.libprunus.ai.client.fixture.ModelPeer
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.EndpointId
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.HandoffEvidence
import spock.lang.AutoCleanup
import spock.lang.Specification

class ModelClientEndpointTlsIntegrationSpec extends Specification {
    private enum Setting { WRONG_THEN_RIGHT, RIGHT_THEN_WRONG }
    private enum Trust { MATCHING, FOREIGN }

    @AutoCleanup ModelPeer hostPeer = StandaloneCalls.answeringTlsPeer(Delivery.SINGLE, ModelPeer.LOOPBACK_ADDRESS)
    @AutoCleanup ModelPeer secondPeer = StandaloneCalls.answeringTlsPeer(Delivery.SINGLE, ModelPeer.LOOPBACK_ADDRESS)
    @AutoCleanup StandaloneCalls host = new StandaloneCalls(Delivery.SINGLE, hostPeer)

    def 'each endpoint reaches its own peer only with the trust configured for it and the endpoint given foreign trust delivers no request'() {
        given:
        def client = host.open(host.builder(secondPeer: secondPeer)
            .tlsContext(ENDPOINT, host.peer.tlsContext())
            .tlsContext(host.secondEndpoint, host.peer.tlsContext()))

        when:
        def matching = host.submit(client, host.request())
        def foreign = host.submit(client, host.request(model: host.secondIdentity))

        then:
        verifyAll {
            matching.outcome() instanceof CallOutcome.Answered
            host.peer.requests().size() == 1
            foreign.outcome() instanceof CallOutcome.Uncertain
            foreign.handoff() instanceof HandoffEvidence.Unproven
            secondPeer.requests().empty
        }
    }

    def 'an endpoint without a configured TLS context keeps the default trust while a configured endpoint of the same client is reached'() {
        given:
        def client = host.open(host.builder(secondPeer: secondPeer).tlsContext(host.secondEndpoint, secondPeer.tlsContext()))

        when:
        def untrusted = host.submit(client, host.request())
        def control = host.submit(client, host.request(model: host.secondIdentity))

        then:
        verifyAll {
            untrusted.outcome() instanceof CallOutcome.Uncertain
            untrusted.handoff() instanceof HandoffEvidence.Unproven
            host.peer.requests().empty
            control.outcome() instanceof CallOutcome.Answered
            secondPeer.requests().size() == 1
        }
    }

    def 'a TLS context set for an unregistered endpoint is not applied to a registered endpoint without its own setting'() {
        given:
        def client = host.open(host.builder(secondPeer: secondPeer)
            .tlsContext(new EndpointId('unregistered-endpoint'), host.peer.tlsContext())
            .tlsContext(host.secondEndpoint, secondPeer.tlsContext()))

        when:
        def unaffected = host.submit(client, host.request())
        def control = host.submit(client, host.request(model: host.secondIdentity))

        then:
        verifyAll {
            host.registrations*.endpoint()*.destination()*.endpoint() == [ENDPOINT, host.secondEndpoint]
            unaffected.outcome() instanceof CallOutcome.Uncertain
            unaffected.handoff() instanceof HandoffEvidence.Unproven
            host.peer.requests().empty
            control.outcome() instanceof CallOutcome.Answered
            secondPeer.requests().size() == 1
        }
    }

    def 'a TLS context set before its endpoint is registered applies to that endpoint when its trust is #trust'() {
        given:
        def context = trust == Trust.MATCHING ? host.peer.tlsContext() : secondPeer.tlsContext()
        def client = host.open(host.builder(before: { it.tlsContext(ENDPOINT, context) }))

        when:
        def result = host.submit(client, host.request())

        then:
        verifyAll {
            (result.outcome() instanceof CallOutcome.Answered) == delivered
            (result.outcome() instanceof CallOutcome.Uncertain) == !delivered
            host.peer.requests().size() == (delivered ? 1 : 0)
        }

        where:
        trust          || delivered
        Trust.MATCHING || true
        Trust.FOREIGN  || false
    }

    def 'setting the TLS context of one endpoint twice uses the last value when #setting'() {
        given:
        def right = host.peer.tlsContext()
        def wrong = secondPeer.tlsContext()
        def builder = host.builder()
        switch (setting) {
            case Setting.WRONG_THEN_RIGHT -> builder.tlsContext(ENDPOINT, wrong).tlsContext(ENDPOINT, right)
            case Setting.RIGHT_THEN_WRONG -> builder.tlsContext(ENDPOINT, right).tlsContext(ENDPOINT, wrong)
        }
        def client = host.open(builder)

        when:
        def result = host.submit(client, host.request())

        then:
        verifyAll {
            (result.outcome() instanceof CallOutcome.Answered) == delivered
            host.peer.requests().size() == (delivered ? 1 : 0)
        }

        where:
        setting                    || delivered
        Setting.WRONG_THEN_RIGHT   || true
        Setting.RIGHT_THEN_WRONG   || false
    }
}
