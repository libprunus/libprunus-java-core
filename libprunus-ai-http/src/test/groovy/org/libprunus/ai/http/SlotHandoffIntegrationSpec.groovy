package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.HttpPeer.response
import static org.libprunus.ai.http.fixture.TransportTestWait.closeWithinBudget
import static org.libprunus.ai.protocol.TransportSubmission.PreExecuteDecision.ALLOW
import static org.libprunus.ai.protocol.TransportSubmission.PreExecuteDecision.CLOSED

import java.time.Duration
import java.time.InstantSource
import java.util.concurrent.atomic.AtomicInteger
import org.libprunus.ai.admission.LocalSlotAuthority
import org.libprunus.ai.admission.SlotAuthority
import org.libprunus.ai.admission.SlotCoordinator
import org.libprunus.ai.admission.SlotHolding
import org.libprunus.ai.admission.SlotProbeResult
import org.libprunus.ai.admission.SlotReading
import org.libprunus.ai.admission.SlotReleaseResult
import org.libprunus.ai.admission.SlotReservation
import org.libprunus.ai.admission.SlotReservationId
import org.libprunus.ai.admission.SlotReservationRequest
import org.libprunus.ai.http.fixture.HttpTransportTestData
import org.libprunus.ai.identity.AccountId
import org.libprunus.ai.identity.BackendId
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.EndpointId
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.InstanceId
import org.libprunus.ai.identity.ReceiverId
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

class SlotHandoffIntegrationSpec extends Specification {

    def "a zero-execute refusal returns capacity and preserves a foreign hold with #mismatch mismatch"() {
        given:
        def data = new HttpTransportTestData()
        def physical = new PhysicalSlot(new BackendId('local-backend'), 1)
        def candidate = new SlotCandidate(new InstanceId('local-instance'), physical, new SlotGeneration(1L))
        def hardTask = Duration.ofSeconds(2)
        def limit = new SlotRegistration.ExclusiveLimit(hardTask, 8, hardTask, Bytes.copyOf([1] as byte[]))
        def registration = SlotRegistration.builder().candidates(Set.of(candidate))
            .exclusiveLimits([(physical): limit]).build()
        def topology = SlotTopology.builder().registration(registration)
            .mode(SlotMode.EXCLUSIVE).candidates([candidate]).build()
        def authority = LocalSlotAuthority.create(registration, Set.of(physical))
        def coordinator = SlotCoordinator.create(authority)
        def sender = data.open(slotCoordinator: coordinator)
        def deadline = data.time.instant().plusSeconds(5)
        def original = data.original(notAfter: deadline, preExecute: { CLOSED })
        def destination = new DestinationBinding(
            mismatch == 'endpoint' ? new EndpointId('other-endpoint') : original.destination().endpoint(),
            mismatch == 'receiver' ? new ReceiverId('other-receiver') : original.destination().receiver(),
            mismatch == 'account' ? new AccountId('other-account') : original.destination().account())
        def requested = SlotReservationRequest.builder().slot(candidate).destination(destination)
            .exchange(mismatch == 'exchange' ? new ExchangeId('foreign-hold') : original.exchange())
            .windowEnd(deadline).topology(topology).build()
        def reservation = authority.hold(requested).reservation()

        when:
        def result = data.send(sender, original, slot: reservation)
        def reading = authority.held(physical)
        data.closeAndDrain(sender)

        then:
        verifyAll {
            result.exchange() == original.exchange()
            !result.executeEntered()
            if (mismatch == null) {
                result instanceof TransportExchange.NotStarted
                result.reason() == TransportExchange.NotStartedReason.ATTEMPT_CLOSED
                reading instanceof SlotReading.Empty
            } else {
                reading == new SlotReading.Held(reservation)
                reading.reservation().request().windowEnd() == deadline
            }
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()

        where:
        mismatch << [null, 'exchange', 'endpoint', 'receiver', 'account']
    }

    def "slot verification and authority availability gate execute with #evidence"() {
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
        def authority = LocalSlotAuthority.create(registration, evidence == 'unverified' ? Set.of() : Set.of(physical))
        def releaseCalls = new AtomicInteger()
        def readingAuthority = [
            hold: { candidateRequest -> authority.hold(candidateRequest) },
            held: { key -> evidence == 'unavailable' ? new SlotReading.Unavailable() : authority.held(key) },
            release: { proof ->
                releaseCalls.incrementAndGet()
                authority.release(proof)
            }
        ] as SlotAuthority
        def coordinator = SlotCoordinator.create(readingAuthority)
        def sender = data.open(slotCoordinator: coordinator)
        def decisions = new AtomicInteger()
        def deadline = data.time.instant().plusSeconds(5)
        def original = data.original(notAfter: deadline, preExecute: { decisions.incrementAndGet(); ALLOW })
        def request = SlotReservationRequest.builder().slot(candidate).destination(original.destination())
            .exchange(original.exchange()).windowEnd(deadline).topology(topology).build()
        def claimed = authority.hold(request)
        def reservation = claimed instanceof SlotHolding.Held ? claimed.reservation() :
            new SlotReservation(new SlotReservationId('unverified'), request)
        data.peer.reply(response(200))

        when:
        def result = data.send(sender, original, slot: reservation)
        def retained = authority.held(physical)
        def release = admitted ? coordinator.releaseVerifiedFinish(reservation) : null
        closeWithinBudget(sender)
        data.peer.drain()

        then:
        verifyAll {
            result.exchange() == original.exchange()
            result.executeEntered() == admitted
            data.capacityReturnedOnce()
            if (admitted) {
                claimed instanceof SlotHolding.Held
                result instanceof TransportExchange.Received
                retained == new SlotReading.Held(reservation)
                retained.reservation().request().windowEnd() == deadline
                retained.reservation().request().hardTaskBound() == hardTask
                release == SlotReleaseResult.RELEASED
                coordinator.held(physical) instanceof SlotReading.Empty
                releaseCalls.get() == 1
                decisions.get() == 1
                data.peer.requests.size() == 1
            } else {
                result instanceof TransportExchange.StoppedBeforeHandoff
                result.reason() == HandoffStopReason.ADMISSION
                if (evidence == 'unverified') {
                    claimed instanceof SlotHolding.Unavailable
                    retained instanceof SlotReading.Unavailable
                } else {
                    claimed instanceof SlotHolding.Held
                    retained == new SlotReading.Held(reservation)
                }
                releaseCalls.get() == 0
                decisions.get() == 0
                data.peer.bytesSeen.get() == 0
            }
        }

        cleanup:
        data?.close()

        where:
        evidence      || admitted
        'verified'    || true
        'unverified'  || false
        'unavailable' || false
    }

    def "takeover becomes eligible at both original bounds and a #outcome.simpleName probe leaves only the allowed slot changes"() {
        given:
        def data = new HttpTransportTestData()
        def physical = new PhysicalSlot(new BackendId('takeover-backend'), 1)
        def candidate = new SlotCandidate(new InstanceId('takeover-instance'), physical, new SlotGeneration(1L))
        def otherPhysical = new PhysicalSlot(physical.backend(), physical.number() + 1)
        def otherCandidate = new SlotCandidate(new InstanceId('other-instance'), otherPhysical, candidate.generation())
        def hardTask = Duration.ofSeconds(2)
        def limit = new SlotRegistration.ExclusiveLimit(hardTask, 8, hardTask, Bytes.copyOf([1] as byte[]))
        def registration = SlotRegistration.builder().candidates(Set.of(candidate, otherCandidate))
            .exclusiveLimits([(physical): limit, (otherPhysical): limit]).build()
        def topology = SlotTopology.builder().registration(registration)
            .mode(SlotMode.EXCLUSIVE).candidates([candidate, otherCandidate]).build()
        def authority = LocalSlotAuthority.create(registration, Set.of(physical, otherPhysical))
        def coordinator = SlotCoordinator.create(authority)
        def windowEnd = data.time.instant().plusSeconds(5)
        def original = data.original(notAfter: windowEnd)
        def request = SlotReservationRequest.builder().slot(candidate).destination(original.destination())
            .exchange(original.exchange()).windowEnd(windowEnd).topology(topology).build()
        def reservation = authority.hold(request).reservation()
        def otherRequest = SlotReservationRequest.builder().slot(otherCandidate).destination(original.destination())
            .exchange(new ExchangeId('other-exchange')).windowEnd(windowEnd).topology(topology).build()
        def otherReservation = authority.hold(otherRequest).reservation()
        def eligibleAt = windowEnd.plus(hardTask)
        def clock = data.time::instant as InstantSource
        def (probe, expected) = [
            (SlotProbeResult.Conclusive)  : [new SlotProbeResult.Conclusive(reservation, Optional.empty()), SlotReleaseResult.RELEASED],
            (SlotProbeResult.Unavailable) : [new SlotProbeResult.Unavailable(), SlotReleaseResult.UNAVAILABLE],
            (SlotProbeResult.Inconclusive): [new SlotProbeResult.Inconclusive(), SlotReleaseResult.REFUSED]
        ][outcome]
        data.open(slotRegistration: registration, slotCoordinator: coordinator)

        when:
        data.time.setUtc(eligibleAt.minusNanos(1))
        def beforeEligibility = coordinator.takeoverProbeReservation(physical, clock)
        def heldBefore = coordinator.held(physical)
        data.time.setUtc(eligibleAt)
        def atEligibility = coordinator.takeoverProbeReservation(physical, clock)
        def release = coordinator.applyTakeoverProbeResult(probe, clock)
        def heldAfter = coordinator.held(physical)

        then:
        verifyAll {
            beforeEligibility.isEmpty()
            heldBefore == new SlotReading.Held(reservation)
            atEligibility == Optional.of(reservation)
            release == expected
            heldAfter == (expected == SlotReleaseResult.RELEASED ? new SlotReading.Empty() : heldBefore)
            coordinator.held(otherPhysical) == new SlotReading.Held(otherReservation)
            data.peer.requests.isEmpty()
            data.peer.bytesSeen.get() == 0
            data.capacityReturnedOnce()
        }

        cleanup:
        data?.close()

        where:
        outcome << SlotProbeResult.permittedSubclasses.toList()
    }
}
