package org.libprunus.ai.http.fixture

import java.time.Duration
import java.time.Instant
import org.libprunus.ai.admission.LocalSlotAuthority
import org.libprunus.ai.admission.SlotReservationRequest
import org.libprunus.ai.identity.BackendId
import org.libprunus.ai.identity.DestinationBinding
import org.libprunus.ai.identity.ExchangeId
import org.libprunus.ai.identity.InstanceId
import org.libprunus.ai.routing.PhysicalSlot
import org.libprunus.ai.routing.SlotCandidate
import org.libprunus.ai.routing.SlotGeneration
import org.libprunus.ai.routing.SlotMode
import org.libprunus.ai.routing.SlotRegistration
import org.libprunus.ai.routing.SlotTopology
import org.libprunus.core.bytes.Bytes

final class ExclusiveSlots {
    static final Duration HARD_TASK = Duration.ofSeconds(2)
    final List<SlotCandidate> candidates
    final SlotRegistration registration
    final SlotTopology topology
    final LocalSlotAuthority authority

    private ExclusiveSlots(List<SlotCandidate> candidates) {
        this.candidates = candidates
        def physicalSlots = candidates*.physical().toSet()
        def limit = new SlotRegistration.ExclusiveLimit(HARD_TASK, 8, HARD_TASK, Bytes.copyOf([1] as byte[]))
        registration = SlotRegistration.builder().candidates(candidates.toSet())
            .exclusiveLimits(physicalSlots.collectEntries { [(it): limit] }).build()
        topology = SlotTopology.builder().registration(registration).mode(SlotMode.EXCLUSIVE).candidates(candidates).build()
        authority = LocalSlotAuthority.create(registration, physicalSlots)
    }

    static ExclusiveSlots of(SlotCandidate... candidates) {
        new ExclusiveSlots(candidates.toList())
    }

    static SlotCandidate candidate(String backend = 'local-backend', int number = 1, long generation = 1L) {
        new SlotCandidate(new InstanceId('local-instance'), new PhysicalSlot(new BackendId(backend), number), new SlotGeneration(generation))
    }

    SlotReservationRequest request(SlotCandidate candidate, DestinationBinding destination, ExchangeId exchange, Instant windowEnd) {
        SlotReservationRequest.builder().slot(candidate).destination(destination).exchange(exchange)
            .windowEnd(windowEnd).topology(topology).build()
    }
}
