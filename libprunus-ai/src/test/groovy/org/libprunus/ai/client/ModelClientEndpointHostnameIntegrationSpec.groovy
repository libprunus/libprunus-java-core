package org.libprunus.ai.client

import static org.libprunus.ai.catalog.fixture.CatalogTestData.ENDPOINT

import org.libprunus.ai.client.fixture.ModelPeer
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.outcome.CallOutcome
import org.libprunus.ai.outcome.HandoffEvidence
import spock.lang.AutoCleanup
import spock.lang.Specification

class ModelClientEndpointHostnameIntegrationSpec extends Specification {
    private static final InetAddress OTHER_ADDRESS = InetAddress.ofLiteral('127.0.0.2')

    @AutoCleanup ModelPeer hostPeer = StandaloneCalls.answeringTlsPeer(Delivery.SINGLE, OTHER_ADDRESS)
    @AutoCleanup ModelPeer secondPeer = StandaloneCalls.answeringTlsPeer(Delivery.SINGLE, ModelPeer.LOOPBACK_ADDRESS)
    @AutoCleanup StandaloneCalls host = new StandaloneCalls(Delivery.SINGLE, hostPeer)

    def 'an endpoint that trusts its peer certificate issued for another address delivers no request while a matching endpoint of the same client does'() {
        given:
        def client = host.open(host.builder(secondPeer: secondPeer)
            .tlsContext(ENDPOINT, host.peer.tlsContext())
            .tlsContext(host.secondEndpoint, secondPeer.tlsContext()))

        when:
        def mismatched = host.submit(client, host.request())
        def control = host.submit(client, host.request(model: host.secondIdentity))

        then:
        verifyAll {
            mismatched.outcome() instanceof CallOutcome.Uncertain
            mismatched.handoff() instanceof HandoffEvidence.Unproven
            host.peer.requests().empty
            control.outcome() instanceof CallOutcome.Answered
            secondPeer.requests().size() == 1
        }
    }
}
