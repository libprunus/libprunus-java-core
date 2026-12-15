package org.libprunus.ai.admission;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.construction.BuilderLifecycle;

public record SlotRelease(SlotReservation reservation, SlotReleaseProof proof) {

    public SlotRelease {
        BuilderLifecycle.require(
                reservation != null && proof != null, "reservation and release proof", DEFAULT, PLURAL);
    }
}
