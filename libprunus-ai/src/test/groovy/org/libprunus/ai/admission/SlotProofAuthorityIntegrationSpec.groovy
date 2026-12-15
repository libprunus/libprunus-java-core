package org.libprunus.ai.admission

import static org.libprunus.ai.admission.fixture.AdmissionTestData.AVAILABLE_BUDGET
import static org.libprunus.ai.admission.fixture.AdmissionTestData.heldSlot
import static org.libprunus.ai.admission.fixture.AdmissionTestData.lostReservation
import static org.libprunus.ai.admission.fixture.AdmissionTestData.slotReservation
import static org.libprunus.ai.routing.fixture.RoutingTestData.candidateAt
import static org.libprunus.ai.routing.fixture.RoutingTestData.registeredSlots
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotCandidate
import static org.libprunus.ai.routing.fixture.RoutingTestData.topologyFor

import java.time.Duration
import java.util.concurrent.atomic.AtomicLong
import org.libprunus.ai.clock.fixture.ControlledWindow
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.InstanceId
import org.libprunus.ai.routing.PhysicalSlot
import org.libprunus.ai.routing.SlotCandidate
import org.libprunus.ai.routing.SlotGeneration
import org.libprunus.ai.routing.SlotRegistration
import spock.lang.Specification

class SlotProofAuthorityIntegrationSpec extends Specification {

    def "host-verified finish releases the reservation and replay leaves the next reservation held"() {
        given:
        def candidate = slotCandidate()
        def slot = new RegisteredSlot(candidate)
        def authority = slot.availableAuthority()
        def coordinator = SlotCoordinator.create(authority)
        def original = heldSlot(authority, slot.request())
        def nextRequest = slot.request(exchange: new ExchangeId('reed-boat-exchange'))

        when:
        def first = coordinator.releaseVerifiedFinish(original)
        def released = coordinator.held(candidate.physical())
        def committedRelease = lastRelease(authority, candidate.physical())
        def next = heldSlot(authority, nextRequest)
        def replay = coordinator.releaseVerifiedFinish(original)

        then:
        verifyAll {
            first == SlotReleaseResult.RELEASED
            released instanceof SlotReading.Empty
            committedRelease == new SlotRelease(original, SlotReleaseProof.verifiedFinish(original))
            replay == SlotReleaseResult.ALREADY_RELEASED
            coordinator.held(candidate.physical()) == new SlotReading.Held(next)
            lastRelease(authority, candidate.physical()).is(committedRelease)
        }
    }

    def "a registered recovery proof opens just its own slot"() {
        given:
        def loss = lostReservation()
        def coordinator = SlotCoordinator.create(loss.authority())
        assert coordinator.held(loss.physical()) instanceof SlotReading.Unavailable

        when:
        def result = coordinator.recoverVerifiedFinish(loss.prior())

        then:
        result == SlotReleaseResult.RELEASED
        coordinator.held(loss.physical()) instanceof SlotReading.Empty
        coordinator.held(loss.otherKey()) instanceof SlotReading.Unavailable
        lastRelease(loss.authority(), loss.physical()) == loss.recovery()
        lastRelease(loss.authority(), loss.otherKey()) == null
    }

    def "recovery without a retained reservation fact keeps the slot unavailable"() {
        given:
        def candidate = slotCandidate()
        def slot = new RegisteredSlot(candidate)
        def original = heldSlot(slot.availableAuthority(), slot.request())
        def authority = LocalSlotAuthority.create(slot.registration(), Set.of())
        def coordinator = SlotCoordinator.create(authority)
        def occupancyBefore = occupancy(authority, candidate.physical())

        when:
        def result = coordinator.recoverVerifiedFinish(original)

        then:
        verifyAll {
            result == SlotReleaseResult.REFUSED
            coordinator.held(candidate.physical()) instanceof SlotReading.Unavailable
            occupancy(authority, candidate.physical()).is(occupancyBefore)
            lastRelease(authority, candidate.physical()) == null
        }
    }

    def "recovery refuses a self-consistent pair with a different #difference and preserves the recovery state"() {
        given:
        def registered = slotCandidate(generation: new SlotGeneration(2L))
        def physical = registered.physical()
        def foreign = slotCandidate([physical: physical, generation: registered.generation()] + override)
        def registration = registeredSlots([registered, foreign])
        def registeredSlot = new RegisteredSlot(registered, registration)
        def original = heldSlot(registeredSlot.availableAuthority(), registeredSlot.request())
        def authority = LocalSlotAuthority.create(registration, Set.of(), [(physical): original])
        def coordinator = SlotCoordinator.create(authority)
        def suppliedRegistration = difference == 'registration' ? registeredSlots([foreign]) : registration
        def suppliedId = difference == 'reservation ID' ? new SlotReservationId('foreign-reservation') : original.id()
        def prior = new SlotReservation(suppliedId, new RegisteredSlot(foreign, suppliedRegistration).request())
        def proof = new SlotRelease(prior, SlotReleaseProof.verifiedFinish(prior))
        def occupancyBefore = occupancy(authority, physical)
        def releaseBefore = lastRelease(authority, physical)
        assert coordinator.held(physical) instanceof SlotReading.Unavailable

        when:
        def coordinated = coordinator.recoverVerifiedFinish(prior)
        def occupancyAfterCoordinated = occupancy(authority, physical)
        def releaseAfterCoordinated = lastRelease(authority, physical)
        def submitted = authority.recover(prior, proof)

        then:
        verifyAll {
            coordinated == SlotReleaseResult.REFUSED
            occupancyAfterCoordinated.is(occupancyBefore)
            releaseAfterCoordinated == releaseBefore
            submitted == SlotReleaseResult.REFUSED
            coordinator.held(physical) instanceof SlotReading.Unavailable
            occupancy(authority, physical).is(occupancyBefore)
            lastRelease(authority, physical) == releaseBefore
        }

        where:
        difference            | override
        'registered identity' | [instance: new InstanceId('reed-boat-instance')]
        'generation'          | [generation: new SlotGeneration(1L)]
        'reservation ID'      | [:]
        'registration'        | [:]
    }

    def "#relationship replacement generation is refused at both release entries without altering the slot"() {
        given:
        def candidate = slotCandidate(generation: new SlotGeneration(2L))
        def slot = new RegisteredSlot(candidate)
        def authority = slot.availableAuthority()
        def coordinator = SlotCoordinator.create(authority)
        def previous = heldSlot(authority, slot.request())
        assert coordinator.releaseNotHandedOff(previous) == SlotReleaseResult.RELEASED
        def current = heldSlot(authority, slot.request(exchange: new ExchangeId('reed-boat-exchange')))
        def committedRelease = lastRelease(authority, candidate.physical())
        def replacement = slotCandidate(generation: new SlotGeneration(generation))
        def supplied = new SlotRelease(current, SlotReleaseProof.verifiedNewGeneration(current, replacement.generation()))

        when:
        def coordinated = coordinator.releaseVerifiedNewGeneration(current, replacement)
        def afterCoordinated = coordinator.held(candidate.physical())
        def releaseAfterCoordinated = lastRelease(authority, candidate.physical())
        def submitted = authority.release(supplied)

        then:
        verifyAll {
            coordinated == SlotReleaseResult.REFUSED
            afterCoordinated == new SlotReading.Held(current)
            releaseAfterCoordinated.is(committedRelease)
            submitted == SlotReleaseResult.REFUSED
            coordinator.held(candidate.physical()) == new SlotReading.Held(current)
            lastRelease(authority, candidate.physical()).is(committedRelease)
        }

        where:
        relationship | generation
        'an older'   | 1L
        'an equal'   | 2L
    }

    def "a release with a #mismatch keeps the current holder and the previous release"() {
        given:
        def candidate = slotCandidate()
        def slot = new RegisteredSlot(candidate)
        def authority = slot.availableAuthority()
        def coordinator = SlotCoordinator.create(authority)
        def previous = heldSlot(authority, slot.request())
        assert coordinator.releaseVerifiedFinish(previous) == SlotReleaseResult.RELEASED
        def current = heldSlot(authority, slot.request(exchange: new ExchangeId('reed-boat-exchange')))
        def committedRelease = lastRelease(authority, candidate.physical())
        def otherCandidate = slotCandidate(physical: candidateAt(2).physical(), generation: new SlotGeneration(2L))
        def forged = new SlotReservation(new SlotReservationId('foreign-reservation'), current.request())

        when:
        def result = switch (mismatch) {
            case 'forged reservation' -> coordinator.releaseVerifiedFinish(forged)
            case 'foreign physical slot' -> coordinator.releaseVerifiedNewGeneration(current, otherCandidate)
            case 'mismatched original' -> authority.release(new SlotRelease(current, SlotReleaseProof.verifiedFinish(previous)))
        }

        then:
        verifyAll {
            result == SlotReleaseResult.REFUSED
            coordinator.held(candidate.physical()) == new SlotReading.Held(current)
            lastRelease(authority, candidate.physical()).is(committedRelease)
        }

        where:
        mismatch << ['forged reservation', 'foreign physical slot', 'mismatched original']
    }

    def "an unavailable authority keeps the original reservation and the previous release"() {
        given:
        def candidate = slotCandidate()
        def slot = new RegisteredSlot(candidate)
        def authority = slot.availableAuthority()
        def previous = heldSlot(authority, slot.request())
        assert SlotCoordinator.create(authority).releaseVerifiedFinish(previous) == SlotReleaseResult.RELEASED
        def current = heldSlot(authority, slot.request(exchange: new ExchangeId('reed-boat-exchange')))
        def committedRelease = lastRelease(authority, candidate.physical())
        def failing = Stub(SlotAuthority) {
            held(candidate.physical()) >> { authority.held(candidate.physical()) }
            release(_ as SlotRelease) >> { throw new IllegalStateException('authority unavailable') }
        }
        def coordinator = SlotCoordinator.create(failing)

        when:
        def result = coordinator.releaseVerifiedFinish(current)

        then:
        result == SlotReleaseResult.UNAVAILABLE
        coordinator.held(candidate.physical()) == new SlotReading.Held(current)
        lastRelease(authority, candidate.physical()).is(committedRelease)
    }

    def "local timeout leaves the original reservation held and the competing request busy"() {
        given:
        def candidate = slotCandidate()
        def slot = new RegisteredSlot(candidate)
        def authority = slot.availableAuthority()
        def coordinator = SlotCoordinator.create(authority)
        def original = heldSlot(authority, slot.request())
        def competing = slot.request(exchange: new ExchangeId('reed-boat-exchange'))
        def monotonicNanos = new AtomicLong()
        def window = ControlledWindow.starting(AVAILABLE_BUDGET, monotonicNanos::get)
        assert window.remaining().total() == AVAILABLE_BUDGET

        when:
        monotonicNanos.set(AVAILABLE_BUDGET.toNanos())

        then:
        verifyAll {
            window.remaining().total() == Duration.ZERO
            coordinator.held(candidate.physical()) == new SlotReading.Held(original)
            authority.hold(competing) instanceof SlotHolding.Busy
            lastRelease(authority, candidate.physical()) == null
        }
    }

    private static Object occupancy(LocalSlotAuthority authority, PhysicalSlot physical) {
        authority.slots.get(physical).occupancy
    }

    private static SlotRelease lastRelease(LocalSlotAuthority authority, PhysicalSlot physical) {
        authority.slots.get(physical).lastRelease
    }

    private record RegisteredSlot(SlotCandidate candidate, SlotRegistration registration) {
        RegisteredSlot(SlotCandidate candidate) {
            this(candidate, registeredSlots([candidate]))
        }

        LocalSlotAuthority availableAuthority() {
            LocalSlotAuthority.create(registration, Set.of(candidate.physical()))
        }

        SlotReservationRequest request(Map overrides = [:]) {
            slotReservation([slot: candidate, topology: topologyFor(registration, [candidate])] + overrides)
        }
    }
}
