package org.libprunus.ai.logging

import static org.libprunus.ai.admission.fixture.AdmissionTestData.occupiedReservation
import static org.libprunus.ai.admission.fixture.AdmissionTestData.slotReservationBuilder
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotCandidate
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotRegistration
import static org.libprunus.ai.routing.fixture.RoutingTestData.topologyBuilder

import java.time.Instant
import org.libprunus.ai.admission.LocalSlotAuthority
import org.libprunus.ai.admission.ReservationOutcome
import org.libprunus.ai.admission.SendCapacityPool
import org.libprunus.ai.admission.SlotReservationId
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.routing.PhysicalSlot
import org.libprunus.ai.routing.SlotGeneration
import org.libprunus.ai.routing.SlotRegistration
import spock.lang.Specification

class AdmissionRefusalLoggingIntegrationSpec extends Specification {
    def "invalid verified empty slots #scenario emit one refusal"() {
        given:
        def registration = slotRegistration()
        def slots = invalidSlots(scenario)
        def log = new RefusalLogCapture()

        when:
        LocalSlotAuthority.create(registration, slots)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid verified empty slots'
        log.assertRefusal(rule.label(), 'verified empty slots')

        cleanup:
        log?.close()

        where:
        scenario                     || rule
        InvalidSlots.MISSING                    || RefusalRule.REQUIRED
        InvalidSlots.TOO_MANY                   || RefusalRule.INVALID_INPUT
        InvalidSlots.WRONG_TYPE                 || RefusalRule.INVALID_INPUT
        InvalidSlots.UNREGISTERED || RefusalRule.INVALID_INPUT
    }

    private Set<?> invalidSlots(InvalidSlots scenario) {
        switch (scenario) {
            case InvalidSlots.MISSING -> null
            case InvalidSlots.TOO_MANY -> Set.of(slotCandidate().physical(), 'other')
            case InvalidSlots.WRONG_TYPE -> Set.of('other')
            case InvalidSlots.UNREGISTERED -> Set.of(new PhysicalSlot(slotCandidate().physical().backend(), 2))
            default -> throw new AssertionError(scenario)
        }
    }

    def "a reservation refuses #scenario with one exact rule and field"() {
        given:
        def builder = slotReservationBuilder(fields)
        def log = new RefusalLogCapture()

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), subject)

        cleanup:
        log?.close()

        where:
        scenario         | fields                                                    || message                                           | subject
        'wrong topology' | [topology: topologyBuilder().build(), slot: slotCandidate(generation: new SlotGeneration(2L))] || 'Slot must belong to the exclusive topology' | 'slot'
        'recovery range' | [windowEnd: Instant.MAX]                                  || 'Slot recovery bounds exceed the supported range' | 'window end'
    }

    def "missing reservation ID logs the field"() {
        given:
        def log = new RefusalLogCapture()

        when:
        new SlotReservationId(null)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Slot reservation id is required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'slot reservation id')

        cleanup:
        log?.close()
    }

    def "missing registration bounds log the field"() {
        given:
        def log = new RefusalLogCapture()

        when:
        SlotRegistration.builder(null)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Construction bounds are required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'construction bounds')

        cleanup:
        log?.close()
    }

    def "a missing reservation outcome logs once and keeps the reservation open"() {
        given:
        def pool = SendCapacityPool.create(1)
        def reservation = occupiedReservation(pool)
        def log = new RefusalLogCapture()

        when:
        reservation.finish(null)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Reservation outcome is required'
        pool.occupied == 1
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'reservation outcome')

        cleanup:
        log?.close()
        reservation?.finish(ReservationOutcome.NOT_HANDED_OFF)
    }
    private enum InvalidSlots {
        MISSING, TOO_MANY, WRONG_TYPE, UNREGISTERED
    }
}
