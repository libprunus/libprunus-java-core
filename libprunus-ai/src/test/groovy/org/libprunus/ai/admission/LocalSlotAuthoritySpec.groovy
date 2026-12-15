package org.libprunus.ai.admission

import static org.libprunus.ai.admission.fixture.AdmissionTestData.heldSlot
import static org.libprunus.ai.admission.fixture.AdmissionTestData.lostReservation
import static org.libprunus.ai.admission.fixture.AdmissionTestData.recoveredReservation
import static org.libprunus.ai.admission.fixture.AdmissionTestData.slotReservation
import static org.libprunus.ai.routing.fixture.RoutingTestData.HARD_TASK_BOUND
import static org.libprunus.ai.routing.fixture.RoutingTestData.exclusiveLimit
import static org.libprunus.ai.routing.fixture.RoutingTestData.registeredSlots
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotCandidate
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotRegistration
import static org.libprunus.ai.routing.fixture.RoutingTestData.topologyFor

import org.libprunus.ai.identity.BackendId
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.InstanceId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.routing.PhysicalSlot
import org.libprunus.ai.routing.SlotGeneration
import spock.lang.Specification

class LocalSlotAuthoritySpec extends Specification {

    def "an equal request replays the reservation with its original window and registered bound"() {
        given:
        def candidate = slotCandidate()
        def physical = candidate.physical()
        def registration = registeredSlots([candidate])
        def topology = topologyFor(registration, [candidate])
        def firstRequest = slotReservation(topology: topology)
        def replayRequest = slotReservation(topology: topology)
        def authority = LocalSlotAuthority.create(registration, Set.of(physical))

        when:
        def first = authority.hold(firstRequest)
        def replay = authority.hold(replayRequest)
        def retained = authority.held(physical)

        then:
        verifyAll {
            first instanceof SlotHolding.Held
            replay == first
            retained == new SlotReading.Held(first.reservation())
            replay.reservation().request().windowEnd() == firstRequest.windowEnd()
            replay.reservation().request().hardTaskBound() == HARD_TASK_BOUND
        }
    }

    def "an exact replay through a separate registration is refused and leaves the original held"() {
        given:
        def candidate = slotCandidate()
        def physical = candidate.physical()
        def trusted = registeredSlots([candidate])
        def foreign = registeredSlots([candidate])
        def original = slotReservation(topology: topologyFor(trusted, [candidate]))
        def replay = slotReservation(topology: topologyFor(foreign, [candidate]))
        def authority = LocalSlotAuthority.create(trusted, Set.of(physical))
        def held = heldSlot(authority, original)
        def log = new RefusalLogCapture()

        when:
        def result = authority.hold(replay)

        then:
        verifyAll {
            replay == original
            result == new SlotHolding.Unavailable()
            authority.held(physical) == new SlotReading.Held(held)
            log.assertRefusal(RefusalRule.REGISTRATION.label(), 'slot hold')
        }

        cleanup:
        log?.close()
    }

    def "registered aliases and generations compete on the one physical key without replacing its reservation"() {
        given:
        def candidate = slotCandidate()
        def physical = candidate.physical()
        def alternate = slotCandidate([
            instance: new InstanceId('reed-boat-instance'), physical: physical,
            generation: new SlotGeneration(candidate.generation().value() + 1)
        ])
        def registration = registeredSlots([candidate, alternate])
        def original = slotReservation(topology: topologyFor(registration, [candidate]))
        def competing = slotReservation([slot: alternate, topology: topologyFor(registration, [alternate])])
        def authority = LocalSlotAuthority.create(registration, Set.of(physical))
        def first = heldSlot(authority, original)

        when:
        def attempt = authority.hold(competing)
        def retained = authority.held(physical)

        then:
        verifyAll {
            attempt instanceof SlotHolding.Busy
            retained == new SlotReading.Held(first)
        }
    }

    def "a topology registered with different evidence cannot reserve the local physical key"() {
        given:
        def candidate = slotCandidate()
        def physical = candidate.physical()
        def local = registeredSlots([candidate])
        def foreign = slotRegistration([
            candidates: Set.of(candidate),
            exclusiveLimits: [(physical): exclusiveLimit(maximumPredictedTokens: local.exclusiveLimits()[physical].maximumPredictedTokens() + 1)]
        ])
        def authority = LocalSlotAuthority.create(local, Set.of(physical))
        def foreignRequest = slotReservation(topology: topologyFor(foreign, [candidate]))
        def localRequest = slotReservation(topology: topologyFor(local, [candidate]))

        def log = new RefusalLogCapture()

        when:
        def refused = authority.hold(foreignRequest)
        def afterRefusal = authority.held(physical)
        def granted = authority.hold(localRequest)

        then:
        verifyAll {
            refused instanceof SlotHolding.Unavailable
            afterRefusal instanceof SlotReading.Empty
            granted instanceof SlotHolding.Held
        }
        log.assertRefusal(RefusalRule.REGISTRATION.label(), 'slot hold')

        cleanup:
        log?.close()
    }

    def "a registration without exclusive evidence refuses an initially verified physical key"() {
        given:
        def candidate = slotCandidate()
        def nonexclusive = slotRegistration(candidates: Set.of(candidate), exclusiveLimits: [:])
        def log = new RefusalLogCapture()

        when:
        LocalSlotAuthority.create(nonexclusive, Set.of(candidate.physical()))

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Invalid verified empty slots'
            log.assertRefusal(RefusalRule.INVALID_INPUT.label(), 'verified empty slots')
        }

        cleanup:
        log?.close()
    }

    def "a registration without exclusive evidence cannot hold the candidate's physical key"() {
        given:
        def candidate = slotCandidate()
        def nonexclusive = slotRegistration(candidates: Set.of(candidate), exclusiveLimits: [:])
        def exclusive = registeredSlots([candidate])
        def request = slotReservation(topology: topologyFor(exclusive, [candidate]))
        def authority = LocalSlotAuthority.create(nonexclusive, Set.of())

        when:
        def holding = authority.hold(request)

        then:
        verifyAll {
            holding instanceof SlotHolding.Unavailable
            authority.held(candidate.physical()) instanceof SlotReading.Unavailable
        }
    }

    def "an unmanaged reservation cannot be held or released through the local registration"() {
        given:
        def localCandidate = slotCandidate()
        def foreignCandidate = slotCandidate(
            physical: new PhysicalSlot(new BackendId('reed-boat-backend'), localCandidate.physical().number())
        )
        def authority = LocalSlotAuthority.create(
            registeredSlots([localCandidate]), Set.of(localCandidate.physical())
        )
        def request = slotReservation(slot: foreignCandidate)
        def external = new SlotReservation(new SlotReservationId('reed-boat-reservation'), request)
        def release = new SlotRelease(external, SlotReleaseProof.notHandedOff(external))

        when:
        def hold = authority.hold(request)
        def reading = authority.held(foreignCandidate.physical())
        def result = authority.release(release)
        def local = authority.held(localCandidate.physical())

        then:
        verifyAll {
            hold instanceof SlotHolding.Unavailable
            reading instanceof SlotReading.Unavailable
            result == SlotReleaseResult.UNAVAILABLE
            local instanceof SlotReading.Empty
        }
    }

    def "held distinguishes an occupied key, a registered empty key and an unmanaged key"() {
        given:
        def candidate = slotCandidate()
        def occupied = candidate.physical()
        def empty = new PhysicalSlot(occupied.backend(), occupied.number() + 1)
        def unmanaged = new PhysicalSlot(new BackendId('reed-boat-backend'), occupied.number())
        def registration = registeredSlots([candidate, slotCandidate(physical: empty)])
        def authority = LocalSlotAuthority.create(registration, Set.of(occupied, empty))
        def request = slotReservation(topology: topologyFor(registration, [candidate]))
        def reservation = heldSlot(authority, request)

        when:
        def occupiedReading = authority.held(occupied)
        def emptyReading = authority.held(empty)
        def unmanagedReading = authority.held(unmanaged)
        def repeatedReading = authority.held(occupied)

        then:
        verifyAll {
            occupiedReading == new SlotReading.Held(reservation)
            emptyReading instanceof SlotReading.Empty
            unmanagedReading instanceof SlotReading.Unavailable
            repeatedReading == occupiedReading
        }
    }

    def "a recreated authority refuses a #attempt hold on the lost key before recovery"() {
        given:
        def loss = lostReservation()
        def request = attempt.request(loss.original(), loss.next())

        when:
        def refused = loss.authority().hold(request)

        then:
        refused instanceof SlotHolding.Unavailable
        loss.authority().held(loss.physical()) instanceof SlotReading.Unavailable

        where:
        attempt << LostKeyAttempt.values()
    }

    def "ordinary release cannot free a lost key on a recreated authority"() {
        given:
        def loss = lostReservation()

        when:
        def ordinaryRelease = loss.authority().release(loss.recovery())

        then:
        ordinaryRelease == SlotReleaseResult.REFUSED
        loss.authority().held(loss.physical()) instanceof SlotReading.Unavailable
    }

    def "matching recovery proof frees only the lost key on a recreated authority"() {
        given:
        def loss = lostReservation()

        when:
        def recovered = loss.authority().recover(loss.prior(), loss.recovery())

        then:
        recovered == SlotReleaseResult.RELEASED
        loss.authority().held(loss.physical()) instanceof SlotReading.Empty
        loss.authority().held(loss.otherKey()) instanceof SlotReading.Unavailable
    }

    def "a recovered key grants a new reservation for the competing request"() {
        given:
        def loss = recoveredReservation()

        when:
        def granted = loss.authority().hold(loss.next())

        then:
        verifyAll {
            granted instanceof SlotHolding.Held
            granted.reservation().request() == loss.next()
            granted.reservation().id() != loss.prior().id()
            loss.authority().held(loss.physical()) == new SlotReading.Held(granted.reservation())
        }
    }

    def "a duplicate recovery leaves the new reservation held"() {
        given:
        def loss = recoveredReservation()
        def granted = heldSlot(loss.authority(), loss.next())

        when:
        def duplicateRecovery = loss.authority().recover(loss.prior(), loss.recovery())

        then:
        duplicateRecovery == SlotReleaseResult.ALREADY_RELEASED
        loss.authority().held(loss.physical()) == new SlotReading.Held(granted)
    }

    def "recovery with a #mismatch mismatch leaves the lost key unavailable"() {
        given:
        def candidate = slotCandidate()
        def physical = candidate.physical()
        def registration = registeredSlots([candidate])
        def topology = topologyFor(registration, [candidate])
        def original = slotReservation(topology: topology)
        def next = slotReservation([topology: topology, exchange: new ExchangeId('reed-boat-exchange')])
        def previous = LocalSlotAuthority.create(registration, Set.of(physical))
        def prior = heldSlot(previous, original)
        def recreated = LocalSlotAuthority.create(registration, Set.of(), [(physical): prior])
        def recovery = mismatchedRelease(mismatch, prior, next)

        when:
        def result = recreated.recover(prior, recovery)

        then:
        result == SlotReleaseResult.REFUSED
        recreated.held(physical) instanceof SlotReading.Unavailable

        where:
        mismatch << ReleaseMismatch.values()
    }

    def "recovery with missing proof leaves the lost key unavailable"() {
        given:
        def loss = lostReservation()

        when:
        loss.authority().recover(loss.prior(), null)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Prior reservation and recovery release are required'
        loss.authority().held(loss.physical()) instanceof SlotReading.Unavailable
    }

    def "release with #basis empties the slot and repeat release leaves the next reservation intact"() {
        given:
        def candidate = slotCandidate()
        def registration = registeredSlots([candidate])
        def topology = topologyFor(registration, [candidate])
        def physical = candidate.physical()
        def authority = LocalSlotAuthority.create(registration, Set.of(physical))
        def original = heldSlot(authority, slotReservation(topology: topology))
        def replacement = slotReservation([topology: topology, exchange: new ExchangeId('reed-boat-exchange')])

        when:
        def released = authority.release(new SlotRelease(original, proofFor(basis, original)))
        def empty = authority.held(physical)
        def current = authority.hold(replacement)
        def repeated = authority.release(new SlotRelease(original, proofFor(basis, original)))
        def retained = authority.held(physical)

        then:
        verifyAll {
            released == SlotReleaseResult.RELEASED
            empty instanceof SlotReading.Empty
            current instanceof SlotHolding.Held
            current.reservation().id() != original.id()
            repeated == SlotReleaseResult.ALREADY_RELEASED
            retained == new SlotReading.Held(current.reservation())
        }

        where:
        basis << SlotReleaseBasis.values()
    }

    def "release with a #mismatch mismatch is refused and leaves the original holder busy"() {
        given:
        def candidate = slotCandidate()
        def registration = registeredSlots([candidate])
        def topology = topologyFor(registration, [candidate])
        def physical = candidate.physical()
        def authority = LocalSlotAuthority.create(registration, Set.of(physical))
        def original = heldSlot(authority, slotReservation(topology: topology))
        def competing = slotReservation([topology: topology, exchange: new ExchangeId('reed-boat-exchange')])
        def release = mismatchedRelease(mismatch, original, competing)

        when:
        def result = authority.release(release)
        def retained = authority.held(physical)
        def anotherHold = authority.hold(competing)

        then:
        verifyAll {
            result == SlotReleaseResult.REFUSED
            retained == new SlotReading.Held(original)
            anotherHold instanceof SlotHolding.Busy
        }

        where:
        mismatch << ReleaseMismatch.values()
    }

    def "#method refuses a null argument and retains the occupied slot"() {
        given:
        def candidate = slotCandidate()
        def registration = registeredSlots([candidate])
        def physical = candidate.physical()
        def authority = LocalSlotAuthority.create(registration, Set.of(physical))
        def original = heldSlot(authority, slotReservation(topology: topologyFor(registration, [candidate])))

        when:
        method.callWithMissingArgument(authority)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == message
            authority.held(physical) == new SlotReading.Held(original)
        }

        where:
        method        || message
        Method.HOLD    || 'Slot request is required'
        Method.HELD    || 'Physical slot is required'
        Method.RELEASE || 'Slot release is required'
    }

    private static SlotRelease mismatchedRelease(
        ReleaseMismatch mismatch, SlotReservation original, SlotReservationRequest competing
    ) {
        def candidate = original.request().slot()
        switch (mismatch) {
            case ReleaseMismatch.RESERVATION_ID:
                def supplied = new SlotReservation(new SlotReservationId('reed-boat-reservation'), original.request())
                return new SlotRelease(supplied, SlotReleaseProof.notHandedOff(supplied))
            case ReleaseMismatch.REQUEST:
                def supplied = new SlotReservation(original.id(), competing)
                return new SlotRelease(supplied, SlotReleaseProof.notHandedOff(supplied))
            case ReleaseMismatch.PROOF:
                def alternate = slotCandidate([
                    instance: new InstanceId('reed-boat-instance'), physical: candidate.physical(),
                    generation: candidate.generation()
                ])
                def differentOriginal = new SlotReservation(original.id(), slotReservation(slot: alternate))
                return new SlotRelease(original, SlotReleaseProof.notHandedOff(differentOriginal))
        }
        throw new AssertionError(mismatch)
    }

    private static SlotReleaseProof proofFor(SlotReleaseBasis basis, SlotReservation original) {
        switch (basis) {
            case SlotReleaseBasis.NOT_HANDED_OFF:
                return SlotReleaseProof.notHandedOff(original)
            case SlotReleaseBasis.VERIFIED_FINISH:
                return SlotReleaseProof.verifiedFinish(original)
            case SlotReleaseBasis.VERIFIED_NEW_GENERATION:
                return SlotReleaseProof.verifiedNewGeneration(
                    original, new SlotGeneration(original.request().slot().generation().value() + 1)
                )
        }
        throw new AssertionError(basis)
    }

    private enum ReleaseMismatch {
        RESERVATION_ID,
        REQUEST,
        PROOF
    }
    private enum LostKeyAttempt {
        ORIGINAL, COMPETING

        SlotReservationRequest request(SlotReservationRequest original, SlotReservationRequest competing) {
            switch (this) {
                case ORIGINAL: return original
                case COMPETING: return competing
            }
            throw new AssertionError(this)
        }
    }

    private enum Method {
        HOLD, HELD, RELEASE

        void callWithMissingArgument(SlotAuthority authority) {
            switch (this) {
                case HOLD:
                    authority.hold(null)
                    return
                case HELD:
                    authority.held(null)
                    return
                case RELEASE:
                    authority.release(null)
                    return
            }
            throw new AssertionError(this)
        }
    }
}
