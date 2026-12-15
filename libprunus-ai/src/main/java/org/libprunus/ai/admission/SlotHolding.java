package org.libprunus.ai.admission;

import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.construction.BuilderLifecycle;

public sealed interface SlotHolding permits SlotHolding.Held, SlotHolding.Busy, SlotHolding.Unavailable {

    record Held(SlotReservation reservation) implements SlotHolding {

        public Held {
            BuilderLifecycle.require(reservation, "reservation", DEFAULT);
        }
    }

    record Busy() implements SlotHolding {}

    record Unavailable() implements SlotHolding {}
}
