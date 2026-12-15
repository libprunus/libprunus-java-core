package org.libprunus.ai.http

import java.time.Duration
import org.libprunus.ai.admission.LocalSlotAuthority
import org.libprunus.ai.admission.SlotCoordinator
import org.libprunus.ai.admission.SlotReading
import org.libprunus.ai.admission.SlotReservationRequest
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.identity.BackendId
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.InstanceId
import org.libprunus.ai.outcome.HandoffEvidence
import org.libprunus.ai.outcome.HandoffStopReason
import org.libprunus.ai.protocol.TransportExchange
import org.libprunus.ai.routing.PhysicalSlot
import org.libprunus.ai.routing.SlotCandidate
import org.libprunus.ai.routing.SlotGeneration
import org.libprunus.ai.routing.SlotMode
import org.libprunus.ai.routing.SlotRegistration
import org.libprunus.ai.routing.SlotTopology
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class ExchangeSenderSlotIntegrationSpec extends Specification {

    private enum Flaw {
        ANOTHER_WINDOW_END('held for another window end') {
            long windowEndShiftSeconds() { 1L }
        },
        NO_DEADLINE('held for an original without a deadline') {
            boolean originalHasDeadline() { false }
        },
        NO_COORDINATOR('checked by a sender without a slot coordinator') {
            boolean senderHasCoordinator() { false }
        },
        TAKEN_OVER('taken over by another exchange after release') {
            boolean takenOverAfterRelease() { true }
        },
        MISSING_SLOT('missing from a slot-registered endpoint') {
            boolean slotSupplied() { false }
        },
        OTHER_REGISTRATION('registered under another slot registration') {
            boolean senderUsesOtherRegistration() { true }
        }

        private final String label

        Flaw(String label) {
            this.label = label
        }

        long windowEndShiftSeconds() { 0L }

        boolean originalHasDeadline() { true }

        boolean senderHasCoordinator() { true }

        boolean takenOverAfterRelease() { false }

        boolean slotSupplied() { true }

        boolean senderUsesOtherRegistration() { false }

        @Override
        String toString() { label }
    }

    def "a slot hold that is #flaw stops the exchange before handoff and leaves the hold in place"() {
        given:
        def data = new HttpTransportTestData()
        def physical = new PhysicalSlot(new BackendId('local-backend'), 1)
        def candidate = new SlotCandidate(new InstanceId('local-instance'), physical, new SlotGeneration(1L))
        def hardTask = Duration.ofSeconds(2)
        def registration = SlotRegistration.builder().candidates(Set.of(candidate))
            .exclusiveLimits([(physical): new SlotRegistration.ExclusiveLimit(
                hardTask, 8, hardTask, Bytes.copyOf([1] as byte[]))]).build()
        def topology = SlotTopology.builder().registration(registration)
            .mode(SlotMode.EXCLUSIVE).candidates([candidate]).build()
        def authority = LocalSlotAuthority.create(registration, Set.of(physical))
        def coordinator = SlotCoordinator.create(authority)
        def deadline = data.time.instant().plusSeconds(5)
        def original = flaw.originalHasDeadline() ? data.original(notAfter: deadline) : data.original()
        def windowEnd = deadline.plusSeconds(flaw.windowEndShiftSeconds())
        def request = SlotReservationRequest.builder().slot(candidate).destination(original.destination())
            .exchange(original.exchange()).windowEnd(windowEnd).topology(topology).build()
        def reservation = authority.hold(request).reservation()
        def otherRegistration = SlotRegistration.builder().candidates(Set.of(candidate))
            .exclusiveLimits([(physical): new SlotRegistration.ExclusiveLimit(
                hardTask.plusSeconds(1), 8, hardTask, Bytes.copyOf([1] as byte[]))]).build()
        def sender = flaw.senderHasCoordinator() ? data.open(
            slotRegistration: flaw.senderUsesOtherRegistration() ? otherRegistration : registration,
            slotCoordinator: coordinator) : data.open()
        def retained = reservation
        if (flaw.takenOverAfterRelease()) {
            coordinator.releaseVerifiedFinish(reservation)
            retained = authority.hold(SlotReservationRequest.builder().slot(candidate)
                .destination(original.destination()).exchange(new ExchangeId('replacement-exchange'))
                .windowEnd(windowEnd).topology(topology).build()).reservation()
        }
        def options = flaw.slotSupplied() ? [slot: reservation] : [:]

        when:
        def result = data.send(options, sender, original)
        def reading = authority.held(physical)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result instanceof TransportExchange.StoppedBeforeHandoff
            result.reason() == HandoffStopReason.ADMISSION
            result.handoff() instanceof HandoffEvidence.Unproven
            !result.executeEntered()
            result.exchange() == original.exchange()
            reading == new SlotReading.Held(retained)
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()

        where:
        flaw << Flaw.values().toList()
    }
}
