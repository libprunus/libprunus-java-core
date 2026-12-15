package org.libprunus.ai.admission

import static org.libprunus.ai.admission.fixture.AdmissionTestData.heldSlot
import static org.libprunus.ai.admission.fixture.AdmissionTestData.slotReservation
import static org.libprunus.ai.routing.fixture.RoutingTestData.registeredSlots
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotCandidate
import static org.libprunus.ai.routing.fixture.RoutingTestData.topologyFor

import java.time.InstantSource
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.InstanceId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.routing.PhysicalSlot
import org.libprunus.ai.routing.SlotGeneration
import spock.lang.Specification

class SlotCoordinatorSpec extends Specification {

    def "creating a coordinator without an authority fails before returning a coordinator"() {
        given:
        SlotAuthority missingAuthority = null

        when:
        SlotCoordinator.create(missingAuthority)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Slot authority is required'
    }

    def "hold accepts an equal request and rejects a reservation for a different exchange"() {
        given:
        def candidate = slotCandidate()
        def topology = topologyFor(registeredSlots([candidate]), [candidate])
        def request = slotReservation(topology: topology)
        def reservation = reservationFor(slotReservation([topology: topology] + replyFields))
        def expected = expectedType == SlotHolding.Held ?
            new SlotHolding.Held(reservation) : new SlotHolding.Unavailable()
        SlotAuthority authority = Mock()
        def coordinator = SlotCoordinator.create(authority)

        when:
        def result = coordinator.hold(request)

        then:
        result == expected
        1 * authority.hold(request) >> new SlotHolding.Held(reservation)
        0 * authority._

        where:
        replyFields                                     || expectedType
        [:]                                             || SlotHolding.Held
        [exchange: new ExchangeId('reed-boat-exchange')] || SlotHolding.Unavailable
    }

    def "hold translates a #response authority response without another authority call"() {
        given:
        def request = slotReservation()
        SlotAuthority authority = Mock()
        def coordinator = SlotCoordinator.create(authority)

        when:
        def result = coordinator.hold(request)

        then:
        result == expected
        1 * authority.hold(request) >> { reply(response) }
        0 * authority._

        where:
        response                      || expected
        new SlotHolding.Busy()         || new SlotHolding.Busy()
        new SlotHolding.Unavailable() || new SlotHolding.Unavailable()
        null                          || new SlotHolding.Unavailable()
        authorityFailure()            || new SlotHolding.Unavailable()
    }

    def "a registered competing instance or generation leaves the original recovery bounds held"() {
        given:
        def original = slotCandidate()
        def physical = original.physical()
        def alternate = slotCandidate(slotFields)
        def registration = registeredSlots([original, alternate])
        def request = slotReservation(topology: topologyFor(registration, [original]))
        def competing = slotReservation([slot: alternate, topology: topologyFor(registration, [alternate])])
        def authority = LocalSlotAuthority.create(registration, Set.of(physical))
        def reservation = heldSlot(authority, request)
        def coordinator = SlotCoordinator.create(authority)

        when:
        def result = coordinator.hold(competing)
        def retained = coordinator.held(physical)

        then:
        verifyAll {
            result instanceof SlotHolding.Busy
            retained == new SlotReading.Held(reservation)
            retained.reservation().request().windowEnd() == request.windowEnd()
            retained.reservation().request().hardTaskBound() == request.hardTaskBound()
        }

        where:
        slotFields << [
            [instance: new InstanceId('reed-boat-instance')],
            [generation: new SlotGeneration(slotCandidate().generation().value() + 1)]
        ]
    }

    def "held accepts a reservation only when its physical key matches the requested key"() {
        given:
        def physical = slotCandidate().physical()
        def reservation = reservationFor(slotReservation(slot: slotCandidate(slotFields)))
        def expected = expectedType == SlotReading.Held ?
            new SlotReading.Held(reservation) : new SlotReading.Unavailable()
        SlotAuthority authority = Mock()
        def coordinator = SlotCoordinator.create(authority)

        when:
        def result = coordinator.held(physical)

        then:
        result == expected
        1 * authority.held(physical) >> new SlotReading.Held(reservation)
        0 * authority._

        where:
        slotFields                                                            || expectedType
        [:]                                                                   || SlotReading.Held
        [physical: new PhysicalSlot(slotCandidate().physical().backend(), 0)] || SlotReading.Unavailable
    }

    def "held translates a #response read without attempting a hold or release"() {
        given:
        def physical = slotCandidate().physical()
        SlotAuthority authority = Mock()
        def coordinator = SlotCoordinator.create(authority)

        when:
        def result = coordinator.held(physical)

        then:
        result == expected
        1 * authority.held(physical) >> { reply(response) }
        0 * authority._

        where:
        response                      || expected
        new SlotReading.Empty()       || new SlotReading.Empty()
        new SlotReading.Unavailable() || new SlotReading.Unavailable()
        null                          || new SlotReading.Unavailable()
        authorityFailure()            || new SlotReading.Unavailable()
    }

    def "a conclusive takeover result one nanosecond early keeps the original hold"() {
        given:
        def candidate = slotCandidate()
        def physical = candidate.physical()
        def registration = registeredSlots([candidate])
        def request = slotReservation(slot: candidate, topology: topologyFor(registration, [candidate]))
        def authority = LocalSlotAuthority.create(registration, Set.of(physical))
        def reservation = heldSlot(authority, request)
        def coordinator = SlotCoordinator.create(authority)
        def premature = InstantSource.fixed(request.windowEnd().plus(request.hardTaskBound()).minusNanos(1))
        def proof = new SlotProbeResult.Conclusive(reservation, Optional.empty())

        when:
        def outcome = coordinator.applyTakeoverProbeResult(proof, premature)

        then:
        verifyAll {
            outcome == SlotReleaseResult.REFUSED
            coordinator.held(physical) == new SlotReading.Held(reservation)
        }
    }

    def "a conclusive takeover result for a stale original leaves the replacement hold on that physical slot"() {
        given:
        def candidate = slotCandidate()
        def physical = candidate.physical()
        def registration = registeredSlots([candidate])
        def topology = topologyFor(registration, [candidate])
        def request = slotReservation(slot: candidate, topology: topology)
        def authority = LocalSlotAuthority.create(registration, Set.of(physical))
        def coordinator = SlotCoordinator.create(authority)
        def original = heldSlot(authority, request)
        coordinator.releaseNotHandedOff(original)
        def replacement = heldSlot(authority, slotReservation(
            slot: candidate, topology: topology, exchange: new ExchangeId('later-slot-exchange')))
        def due = InstantSource.fixed(request.windowEnd().plus(request.hardTaskBound()))
        def staleProof = new SlotProbeResult.Conclusive(original, Optional.empty())

        when:
        def outcome = coordinator.applyTakeoverProbeResult(staleProof, due)

        then:
        verifyAll {
            outcome == SlotReleaseResult.REFUSED
            coordinator.held(physical) == new SlotReading.Held(replacement)
        }
    }

    def "a due takeover proof for a #change replacement releases only a newer generation of the original slot"() {
        given:
        def candidate = slotCandidate(generation: new SlotGeneration(2L))
        def physical = candidate.physical()
        def registration = registeredSlots([candidate])
        def request = slotReservation(slot: candidate, topology: topologyFor(registration, [candidate]))
        def authority = LocalSlotAuthority.create(registration, Set.of(physical))
        def coordinator = SlotCoordinator.create(authority)
        def original = heldSlot(authority, request)
        def due = InstantSource.fixed(request.windowEnd().plus(request.hardTaskBound()))
        def replacement = slotCandidate(
            physical: replacementPhysical, generation: new SlotGeneration(candidate.generation().value() + offset))
        def proof = new SlotProbeResult.Conclusive(original, Optional.of(replacement))

        when:
        def outcome = coordinator.applyTakeoverProbeResult(proof, due)

        then:
        verifyAll {
            outcome == expected
            coordinator.held(physical) == (expected == SlotReleaseResult.RELEASED ?
                new SlotReading.Empty() : new SlotReading.Held(original))
        }

        where:
        change               | replacementPhysical                                                | offset || expected
        'foreign newer'      | new PhysicalSlot(slotCandidate().physical().backend(), 0)          | 1L     || SlotReleaseResult.REFUSED
        'same generation'    | slotCandidate().physical()                                         | 0L     || SlotReleaseResult.REFUSED
        'older generation'   | slotCandidate().physical()                                         | -1L    || SlotReleaseResult.REFUSED
        'newer generation'   | slotCandidate().physical()                                         | 1L     || SlotReleaseResult.RELEASED
    }

    def "proven #basis releases the slot and repeating the proof reports ALREADY_RELEASED"() {
        given:
        def candidate = slotCandidate()
        def physical = candidate.physical()
        def registration = registeredSlots([candidate])
        def request = slotReservation(topology: topologyFor(registration, [candidate]))
        def authority = LocalSlotAuthority.create(registration, Set.of(physical))
        def reservation = heldSlot(authority, request)
        def coordinator = SlotCoordinator.create(authority)

        when:
        def released = releaseFor(coordinator, reservation, basis)
        def reading = coordinator.held(physical)
        def repeated = releaseFor(coordinator, reservation, basis)

        then:
        verifyAll {
            released == SlotReleaseResult.RELEASED
            reading instanceof SlotReading.Empty
            repeated == SlotReleaseResult.ALREADY_RELEASED
        }

        where:
        basis << SlotReleaseBasis.values()
    }

    def "new-generation release refuses a #change replacement before calling the authority"() {
        given:
        def reservation = reservationFor(slotReservation())
        def replacement = slotCandidate(overrides)
        SlotAuthority authority = Mock()
        def coordinator = SlotCoordinator.create(authority)

        def log = new RefusalLogCapture()

        when:
        def result = coordinator.releaseVerifiedNewGeneration(reservation, replacement)

        then:
        result == SlotReleaseResult.REFUSED
        0 * authority._
        log.assertRefusal(rule, 'slot release')

        cleanup:
        log?.close()

        where:
        change               | overrides || rule
        'different slot'     | [physical: new PhysicalSlot(slotCandidate().physical().backend(), 0),
                               generation: new SlotGeneration(slotCandidate().generation().value() + 1)] || RefusalRule.PHYSICAL_SLOT.label()
        'same generation'    | [:] || RefusalRule.GENERATION.label()
        'earlier generation' | [generation: new SlotGeneration(slotCandidate().generation().value() - 1)] || RefusalRule.GENERATION.label()
    }

    def "a release refused for a #ordering generation leaves the same local reservation held"() {
        given:
        def candidate = slotCandidate()
        def physical = candidate.physical()
        def registration = registeredSlots([candidate])
        def request = slotReservation(topology: topologyFor(registration, [candidate]))
        def authority = LocalSlotAuthority.create(registration, Set.of(physical))
        def reservation = heldSlot(authority, request)
        def coordinator = SlotCoordinator.create(authority)
        def replacement = slotCandidate([
            physical: physical, generation: new SlotGeneration(candidate.generation().value() + offset)
        ])

        when:
        def refused = coordinator.releaseVerifiedNewGeneration(reservation, replacement)
        def retained = coordinator.held(physical)

        then:
        verifyAll {
            refused == SlotReleaseResult.REFUSED
            retained == new SlotReading.Held(reservation)
        }

        where:
        ordering  | offset
        'same'    | 0
        'earlier' | -1
    }

    def "a new-generation release sends the exact proof and reports #expected for a #response authority result"() {
        given:
        def reservation = reservationFor(slotReservation())
        def original = reservation.request().slot()
        def replacement = slotCandidate(generation: new SlotGeneration(original.generation().value() + 1))
        def expectedRelease = new SlotRelease(reservation,
            SlotReleaseProof.verifiedNewGeneration(reservation, replacement.generation()))
        SlotAuthority authority = Mock()
        def coordinator = SlotCoordinator.create(authority)

        when:
        def result = coordinator.releaseVerifiedNewGeneration(reservation, replacement)

        then:
        result == expected
        1 * authority.release(expectedRelease) >> { reply(response) }
        0 * authority._

        where:
        response                  || expected
        SlotReleaseResult.RELEASED || SlotReleaseResult.RELEASED
        SlotReleaseResult.REFUSED  || SlotReleaseResult.REFUSED
        null                       || SlotReleaseResult.UNAVAILABLE
        authorityFailure()         || SlotReleaseResult.UNAVAILABLE
    }

    def "an authority exception on verified finish returns UNAVAILABLE without another authority call"() {
        given:
        def reservation = reservationFor(slotReservation())
        def expectedRelease = new SlotRelease(reservation,
            SlotReleaseProof.verifiedFinish(reservation))
        SlotAuthority authority = Mock()
        def coordinator = SlotCoordinator.create(authority)

        when:
        def result = coordinator.releaseVerifiedFinish(reservation)

        then:
        result == SlotReleaseResult.UNAVAILABLE
        1 * authority.release(expectedRelease) >> {
            throw new IllegalStateException('Synthetic authority release failure')
        }
        0 * authority._
    }

    private static SlotReservation reservationFor(SlotReservationRequest request) {
        new SlotReservation(new SlotReservationId('paper-kite-reservation'), request)
    }

    private static SlotReleaseResult releaseFor(
        SlotCoordinator coordinator, SlotReservation reservation, SlotReleaseBasis basis
    ) {
        switch (basis) {
            case SlotReleaseBasis.NOT_HANDED_OFF:
                return coordinator.releaseNotHandedOff(reservation)
            case SlotReleaseBasis.VERIFIED_FINISH:
                return coordinator.releaseVerifiedFinish(reservation)
            case SlotReleaseBasis.VERIFIED_NEW_GENERATION:
                def original = reservation.request().slot()
                return coordinator.releaseVerifiedNewGeneration(reservation, slotCandidate([
                    physical: original.physical(), generation: new SlotGeneration(original.generation().value() + 1)
                ]))
        }
        throw new AssertionError(basis)
    }

    private static Object reply(Object response) {
        if (response instanceof RuntimeException) {
            throw response
        }
        response
    }

    private static IllegalStateException authorityFailure() {
        new IllegalStateException('Synthetic authority failure')
    }
}
