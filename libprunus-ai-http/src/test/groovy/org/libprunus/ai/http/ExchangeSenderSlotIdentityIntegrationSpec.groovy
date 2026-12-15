package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.HttpPeer.response

import org.libprunus.ai.admission.SlotCoordinator
import org.libprunus.ai.admission.SlotReading
import org.libprunus.ai.admission.SlotReservation
import org.libprunus.ai.http.fixture.ExclusiveSlots
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.HandoffStopReason
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.routing.SlotCandidate
import spock.lang.Specification

class ExchangeSenderSlotIdentityIntegrationSpec extends Specification {

    private enum Presented { EXACT, OTHER_BACKEND, OTHER_NUMBER, OTHER_GENERATION }

    def "a reservation presenting #presented is #verdict while the hold of the exact reservation stays in place"() {
        given:
        def data = new HttpTransportTestData()
        def exact = ExclusiveSlots.candidate()
        def otherBackend = ExclusiveSlots.candidate('other-backend')
        def otherNumber = ExclusiveSlots.candidate('local-backend', 2)
        def otherGeneration = ExclusiveSlots.candidate('local-backend', 1, 2L)
        def slots = ExclusiveSlots.of(exact, otherBackend, otherNumber, otherGeneration)
        def authority = slots.authority
        def sender = data.open(slotRegistration: slots.registration, slotCoordinator: SlotCoordinator.create(authority))
        def deadline = data.time.instant().plusSeconds(5)
        def original = data.original(notAfter: deadline)
        def requestFor = { SlotCandidate candidate -> slots.request(candidate, original.destination(), original.exchange(), deadline) }
        def held = authority.hold(requestFor(exact)).reservation()
        def presentedCandidate = [
            (Presented.EXACT): exact, (Presented.OTHER_BACKEND): otherBackend,
            (Presented.OTHER_NUMBER): otherNumber, (Presented.OTHER_GENERATION): otherGeneration
        ][presented]
        def reservation = presented == Presented.EXACT ? held : new SlotReservation(held.id(), requestFor(presentedCandidate))
        data.peer.reply(response(200))

        when:
        def result = data.send(sender, original, slot: reservation)
        def reading = authority.held(exact.physical())
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result.exchange() == original.exchange()
            reading == new SlotReading.Held(held)
            data.capacityReturnedOnce()
            if (submitted) {
                result instanceof TransportExchange.Received
                result.executeEntered()
                data.peer.requests.size() == 1
            } else {
                result instanceof TransportExchange.StoppedBeforeHandoff
                result.reason() == HandoffStopReason.ADMISSION
                result.handoff() instanceof HandoffEvidence.Unproven
                !result.executeEntered()
                data.peer.requests.isEmpty()
                data.peer.bytesSeen.get() == 0
            }
        }

        cleanup:
        data?.close()

        where:
        presented                    || submitted
        Presented.EXACT              || true
        Presented.OTHER_BACKEND      || false
        Presented.OTHER_NUMBER       || false
        Presented.OTHER_GENERATION   || false

        verdict = submitted ? 'submitted once' : 'refused before handoff'
    }
}
