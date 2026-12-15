package org.libprunus.ai.admission.fixture

import static org.libprunus.ai.identity.fixture.IdentityTestData.destination
import static org.libprunus.ai.identity.fixture.IdentityTestData.model
import static org.libprunus.ai.routing.fixture.RoutingTestData.populate
import static org.libprunus.ai.routing.fixture.RoutingTestData.registeredSlots
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotCandidate
import static org.libprunus.ai.routing.fixture.RoutingTestData.topologyFor

import java.time.Duration
import java.time.Instant
import java.util.function.Supplier
import org.libprunus.ai.admission.AdmissionOperation
import org.libprunus.ai.admission.AdmissionRequest
import org.libprunus.ai.admission.CallReservation
import org.libprunus.ai.admission.HostCallAdmission
import org.libprunus.ai.admission.LocalSlotAuthority
import org.libprunus.ai.admission.ReservationOutcome
import org.libprunus.ai.admission.SendCapacityPool
import org.libprunus.ai.admission.SlotAuthority
import org.libprunus.ai.admission.SlotRelease
import org.libprunus.ai.admission.SlotReleaseProof
import org.libprunus.ai.admission.SlotReservation
import org.libprunus.ai.admission.SlotReservationRequest
import org.libprunus.ai.clock.CallWindow
import org.libprunus.ai.clock.CancellationSignal
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.routing.PhysicalSlot

final class AdmissionTestData {
    static final Duration AVAILABLE_BUDGET = Duration.ofSeconds(1)
    static final Instant ORIGINAL_WINDOW_END = Instant.EPOCH.plus(AVAILABLE_BUDGET)

    static AdmissionRequest.Builder admissionBuilder(Map overrides = [:], Set<String> omitted = Set.of()) {
        populate(AdmissionRequest.builder(), [
            operation: AdmissionOperation.SINGLE, destination: destination(), model: model()
        ] + overrides, omitted)
    }

    static AdmissionRequest admission(Map overrides = [:]) {
        admissionBuilder(overrides).build()
    }

    static SlotReservationRequest.Builder slotReservationBuilder(Map overrides = [:], Set<String> omitted = Set.of()) {
        def values = [
            slot: slotCandidate(), destination: destination(), exchange: new ExchangeId('paper-kite-exchange'),
            windowEnd: ORIGINAL_WINDOW_END
        ] + overrides
        if (!values.containsKey('topology') && !omitted.contains('topology')) {
            def candidate = values.slot ?: slotCandidate()
            values.topology = topologyFor(registeredSlots([candidate]), [candidate])
        }
        populate(SlotReservationRequest.builder(), values, omitted)
    }

    static SlotReservationRequest slotReservation(Map overrides = [:]) {
        slotReservationBuilder(overrides).build()
    }

    static CallReservation occupiedReservation(SendCapacityPool pool) {
        pool.tryAcquire()
    }

    static CallReservation heldReservation(HostCallAdmission host, AdmissionRequest request,
                                           CancellationSignal cancellation = CancellationSignal.none()) {
        host.acquire(request, window(), cancellation).reservation()
    }

    static CallReservation settledReservation(HostCallAdmission host, AdmissionRequest request, ReservationOutcome outcome) {
        def reservation = heldReservation(host, request)
        reservation.finish(outcome)
        reservation
    }

    static SlotReservation heldSlot(SlotAuthority authority, SlotReservationRequest request) {
        authority.hold(request).reservation()
    }

    static LostReservation lostReservation() {
        def candidate = slotCandidate()
        def physical = candidate.physical()
        def otherKey = new PhysicalSlot(physical.backend(), physical.number() + 1)
        def registration = registeredSlots([candidate, slotCandidate(physical: otherKey)])
        def topology = topologyFor(registration, [candidate])
        def original = slotReservation(topology: topology)
        def next = slotReservation(topology: topology, exchange: new ExchangeId('recovery-next-exchange'))
        def previous = LocalSlotAuthority.create(registration, Set.of(physical))
        def prior = heldSlot(previous, original)
        def recreated = LocalSlotAuthority.create(registration, Set.of(), [(physical): prior])
        def recovery = new SlotRelease(prior, SlotReleaseProof.verifiedFinish(prior))
        new LostReservation(
            authority: recreated, original: original, next: next, prior: prior,
            recovery: recovery, physical: physical, otherKey: otherKey
        )
    }

    static LostReservation recoveredReservation() {
        def loss = lostReservation()
        loss.authority().recover(loss.prior(), loss.recovery())
        loss
    }

    record LostReservation(LocalSlotAuthority authority, SlotReservationRequest original, SlotReservationRequest next,
                           SlotReservation prior, SlotRelease recovery, PhysicalSlot physical, PhysicalSlot otherKey) {}

    static CallWindow window(Duration total = AVAILABLE_BUDGET) {
        suppliedWindow { CallWindow.Remaining.builder().total(total).build() }
    }
    static CallWindow suppliedWindow(Supplier<CallWindow.Remaining> supplier) {
        new CallWindow(supplier)
    }
}
