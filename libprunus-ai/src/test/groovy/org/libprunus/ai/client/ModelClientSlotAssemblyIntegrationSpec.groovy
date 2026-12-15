package org.libprunus.ai.client

import static org.libprunus.ai.catalog.fixture.CatalogTestData.ENDPOINT
import static org.libprunus.ai.routing.fixture.RoutingTestData.exclusiveLimit
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotCandidate
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotRegistration

import org.libprunus.ai.admission.LocalSlotAuthority
import org.libprunus.ai.admission.SlotCoordinator
import org.libprunus.ai.client.fixture.ModelPeer
import org.libprunus.ai.client.fixture.SlotAuthorityProbe
import org.libprunus.ai.client.fixture.StandaloneCalls
import org.libprunus.ai.identity.BackendId
import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.EndpointId
import org.libprunus.ai.routing.PhysicalSlot
import org.libprunus.core.credential.CredentialSource
import spock.lang.AutoCleanup
import spock.lang.Specification

class ModelClientSlotAssemblyIntegrationSpec extends Specification {
    private enum Authority { ABSENT, UNAVAILABLE }

    private static final String EXCLUSIVE_REFUSAL = 'Exclusive endpoint requires verified registration'

    @AutoCleanup ModelPeer hostPeer = StandaloneCalls.answeringPeer(Delivery.SINGLE)
    @AutoCleanup ModelPeer secondPeer = StandaloneCalls.answeringPeer(Delivery.SINGLE)
    @AutoCleanup StandaloneCalls host = new StandaloneCalls(Delivery.SINGLE, hostPeer)

    def 'an exclusive slot registration reaches assembly and the build is refused when its coordinator is #authority'() {
        given:
        def registration = slotRegistration()
        def builder = host.builder().slotRegistration(ENDPOINT, registration)
        if (authority == Authority.UNAVAILABLE) {
            builder.slotCoordinator(SlotCoordinator.create(LocalSlotAuthority.create(registration, Set.of())))
        }

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == EXCLUSIVE_REFUSAL
            host.peer.requests().empty
        }

        where:
        authority << Authority.values()
    }

    def 'an exclusive slot registration set before its endpoint is registered still reaches assembly'() {
        given:
        def registration = slotRegistration()
        def builder = host.builder(before: { it.slotRegistration(ENDPOINT, registration) })

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == EXCLUSIVE_REFUSAL
            host.peer.requests().empty
        }
    }

    def 'an exclusive slot registration refused at assembly leaves the credential source unused and holds no slots'() {
        given:
        def registration = slotRegistration()
        def source = Mock(CredentialSource)
        def authority = new SlotAuthorityProbe(LocalSlotAuthority.create(registration, Set.of()))
        def builder = host.builder(credentials: source).slotRegistration(ENDPOINT, registration)
            .slotCoordinator(SlotCoordinator.create(authority))

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        0 * source._
        verifyAll {
            refusal.message == EXCLUSIVE_REFUSAL
            authority.readings == registration.exclusiveLimits().keySet().toList()
            authority.holds.empty
            host.peer.requests().empty
        }
    }

    def 'an exclusive slot registration with a coordinator that verifies its slots builds a client that holds none of them'() {
        given:
        def registration = slotRegistration()
        def physicalSlots = registration.exclusiveLimits().keySet()
        def authority = new SlotAuthorityProbe(LocalSlotAuthority.create(registration, physicalSlots))
        def builder = host.builder().slotRegistration(ENDPOINT, registration).slotCoordinator(SlotCoordinator.create(authority))

        when:
        host.open(builder)

        then:
        verifyAll {
            !physicalSlots.empty
            authority.readings == physicalSlots.toList()
            authority.holds.empty
            host.peer.requests().empty
        }
    }

    def 'an exclusive slot registration for an endpoint nobody registered neither demands a coordinator nor consults the authority'() {
        given:
        def registration = slotRegistration()
        def authority = new SlotAuthorityProbe(LocalSlotAuthority.create(registration, registration.exclusiveLimits().keySet()))
        def builder = host.builder().slotRegistration(new EndpointId('unregistered-endpoint'), registration)
            .slotCoordinator(SlotCoordinator.create(authority))

        when:
        host.open(builder)

        then:
        verifyAll {
            host.registrations*.endpoint()*.destination()*.endpoint() == [ENDPOINT]
            authority.readings.empty
            authority.holds.empty
            host.peer.requests().empty
        }
    }

    def 'two endpoints registered with one slot registration are both verified by the one authority of their shared physical slot'() {
        given:
        def registration = slotRegistration()
        def physicalSlots = registration.exclusiveLimits().keySet().toList()
        def authority = new SlotAuthorityProbe(LocalSlotAuthority.create(registration, physicalSlots.toSet()))
        def builder = host.builder(secondPeer: secondPeer).slotRegistration(ENDPOINT, registration)
            .slotRegistration(host.secondEndpoint, registration).slotCoordinator(SlotCoordinator.create(authority))

        when:
        host.open(builder)

        then:
        verifyAll {
            physicalSlots.size() == 1
            authority.readings == physicalSlots * 2
            authority.holds.empty
            host.peer.requests().empty
            secondPeer.requests().empty
        }
    }

    def 'an endpoint registered with a physical slot its coordinator cannot verify is refused although another endpoint of the client is verified'() {
        given:
        def verified = slotRegistration()
        def foreignCandidate = slotCandidate(physical: new PhysicalSlot(new BackendId('reed-boat-backend'), 1))
        def foreign = slotRegistration(candidates: Set.of(foreignCandidate),
            exclusiveLimits: [(foreignCandidate.physical()): exclusiveLimit()])
        def authority = new SlotAuthorityProbe(LocalSlotAuthority.create(verified, verified.exclusiveLimits().keySet()))
        def builder = host.builder(secondPeer: secondPeer).slotRegistration(ENDPOINT, verified)
            .slotRegistration(host.secondEndpoint, foreign).slotCoordinator(SlotCoordinator.create(authority))

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == EXCLUSIVE_REFUSAL
            authority.readings == verified.exclusiveLimits().keySet().toList() + foreignCandidate.physical()
            authority.holds.empty
            host.peer.requests().empty
            secondPeer.requests().empty
        }
    }
}
