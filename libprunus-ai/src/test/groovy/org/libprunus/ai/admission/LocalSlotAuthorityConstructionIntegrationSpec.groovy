package org.libprunus.ai.admission

import static org.libprunus.ai.admission.fixture.AdmissionTestData.heldSlot
import static org.libprunus.ai.admission.fixture.AdmissionTestData.slotReservation
import static org.libprunus.ai.routing.fixture.RoutingTestData.candidateAt
import static org.libprunus.ai.routing.fixture.RoutingTestData.registeredSlots
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotCandidate
import static org.libprunus.ai.routing.fixture.RoutingTestData.topologyFor

import org.libprunus.ai.identity.BackendId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.routing.PhysicalSlot
import org.libprunus.ai.routing.SlotRegistration
import spock.lang.Specification

class LocalSlotAuthorityConstructionIntegrationSpec extends Specification {
    private enum Recovery { EXCESS, WRONG_KEY_TYPE, WRONG_VALUE_TYPE, UNREGISTERED, ALREADY_EMPTY,
        WRONG_PHYSICAL, FOREIGN_REGISTRATION }
    def "creating an authority requires a registration"() {
        given:
        SlotRegistration missing = null

        when:
        LocalSlotAuthority.create(missing, Set.of())

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Slot registration is required'
    }

    def "creating a local authority refuses #scenario"() {
        given:
        def candidate = slotCandidate()
        def registration = registeredSlots([candidate])
        def log = new RefusalLogCapture()

        when:
        LocalSlotAuthority.create(registration, verified)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Invalid verified empty slots'
        log.assertRefusal(rule.label(), 'verified empty slots')

        cleanup:
        log?.close()

        where:
        scenario                   | verified                                                 || rule
        'missing verified slots'   | null                                                     || RefusalRule.REQUIRED
        'unregistered physical key' | Set.of(new PhysicalSlot(new BackendId('remote-kite'), 0)) || RefusalRule.INVALID_INPUT
    }

    def 'recovery input must prove a retained reservation for its own occupied slot in this registration'() {
        given:
        def occupied = candidateAt(1)
        def empty = candidateAt(2)
        def vacant = candidateAt(3)
        def registration = registeredSlots([occupied, empty, vacant])
        def original = LocalSlotAuthority.create(registration, Set.of(occupied.physical()))
        def request = slotReservation(slot: occupied, topology: topologyFor(registration, [occupied]))
        def retained = heldSlot(original, request)
        def entries = switch (recovery) {
            case Recovery.EXCESS -> [(occupied.physical()): retained, (empty.physical()): retained, (vacant.physical()): retained]
            case Recovery.WRONG_KEY_TYPE -> ['candidate': retained]
            case Recovery.WRONG_VALUE_TYPE -> [(occupied.physical()): 'reservation']
            case Recovery.UNREGISTERED -> [(candidateAt(4).physical()): retained]
            case Recovery.ALREADY_EMPTY -> [(empty.physical()): retained]
            case Recovery.WRONG_PHYSICAL -> [(vacant.physical()): retained]
            case Recovery.FOREIGN_REGISTRATION -> {
                def foreign = registeredSlots([occupied])
                def authority = LocalSlotAuthority.create(foreign, Set.of(occupied.physical()))
                def foreignRequest = slotReservation(slot: occupied, topology: topologyFor(foreign, [occupied]))
                yield [(occupied.physical()): heldSlot(authority, foreignRequest)]
            }
        }

        when:
        LocalSlotAuthority.create(registration, Set.of(empty.physical()), entries)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Invalid recovery reservations'
            original.held(occupied.physical()) == new SlotReading.Held(retained)
        }

        where:
        recovery << Recovery.values()
    }
}
