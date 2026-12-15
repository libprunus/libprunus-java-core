package org.libprunus.ai.admission;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;

public record SlotReservation(SlotReservationId id, SlotReservationRequest request) {

    public SlotReservation {
        BuilderLifecycle.require(id != null && request != null, "reservation id and request", DEFAULT, PLURAL);
    }

    boolean matchesOriginal(@Nullable SlotReservation other) {
        return other != null && id.equals(other.id) && request.matchesOriginal(other.request);
    }
}
