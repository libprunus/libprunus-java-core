package org.libprunus.ai.admission;

import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Optional;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.routing.SlotCandidate;

public sealed interface SlotProbeResult
        permits SlotProbeResult.Conclusive, SlotProbeResult.Unavailable, SlotProbeResult.Inconclusive {

    /** An empty replacement attests verified finish of the original reservation. */
    record Conclusive(SlotReservation original, Optional<SlotCandidate> replacement) implements SlotProbeResult {

        public Conclusive {
            BuilderLifecycle.require(original, "original reservation", DEFAULT);
            BuilderLifecycle.require(replacement, "replacement slot observation", DEFAULT);
        }
    }

    record Unavailable() implements SlotProbeResult {}

    record Inconclusive() implements SlotProbeResult {}
}
