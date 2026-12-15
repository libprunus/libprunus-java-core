package org.libprunus.ai.admission;

import org.libprunus.ai.routing.PhysicalSlot;

public interface SlotAuthority {

    /** An exact repeat returns the original reservation. */
    SlotHolding hold(SlotReservationRequest request);

    SlotReading held(PhysicalSlot slot);

    SlotReleaseResult release(SlotRelease release);

    default SlotReleaseResult recover(SlotRelease release) {
        return SlotReleaseResult.UNAVAILABLE;
    }
}
