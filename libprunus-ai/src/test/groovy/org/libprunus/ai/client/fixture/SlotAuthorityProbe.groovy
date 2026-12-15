package org.libprunus.ai.client.fixture

import java.util.concurrent.CopyOnWriteArrayList
import org.libprunus.ai.admission.SlotAuthority
import org.libprunus.ai.admission.SlotHolding
import org.libprunus.ai.admission.SlotReading
import org.libprunus.ai.admission.SlotRelease
import org.libprunus.ai.admission.SlotReleaseResult
import org.libprunus.ai.admission.SlotReservationRequest
import org.libprunus.ai.routing.PhysicalSlot

final class SlotAuthorityProbe implements SlotAuthority {
    final List<PhysicalSlot> readings = new CopyOnWriteArrayList<>()
    final List<SlotReservationRequest> holds = new CopyOnWriteArrayList<>()
    private final SlotAuthority delegate

    SlotAuthorityProbe(SlotAuthority delegate) {
        this.delegate = delegate
    }

    @Override
    SlotHolding hold(SlotReservationRequest request) {
        holds.add(request)
        delegate.hold(request)
    }

    @Override
    SlotReading held(PhysicalSlot slot) {
        readings.add(slot)
        delegate.held(slot)
    }

    @Override
    SlotReleaseResult release(SlotRelease release) {
        delegate.release(release)
    }
}
