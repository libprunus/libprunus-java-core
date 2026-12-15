package org.libprunus.ai.admission;

import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.construction.BuilderLifecycle;

public sealed interface SlotReading permits SlotReading.Held, SlotReading.Empty, SlotReading.Unavailable {

    record Held(SlotReservation reservation) implements SlotReading {

        public Held {
            BuilderLifecycle.require(reservation, "reservation", DEFAULT);
        }
    }

    record Empty() implements SlotReading {}

    record Unavailable() implements SlotReading {}
}
