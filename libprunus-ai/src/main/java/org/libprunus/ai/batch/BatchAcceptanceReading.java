package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

public sealed interface BatchAcceptanceReading
        permits BatchAcceptanceReading.Recorded, BatchAcceptanceReading.Unavailable {

    record Recorded(AcceptanceTiming timing) implements BatchAcceptanceReading {
        public Recorded {
            require(timing, "timing", DEFAULT);
        }
    }

    record Unavailable() implements BatchAcceptanceReading {}
}
