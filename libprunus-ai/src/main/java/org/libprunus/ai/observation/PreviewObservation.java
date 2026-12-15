package org.libprunus.ai.observation;

import static org.libprunus.ai.construction.ConstructionBounds.isPositive;
import static org.libprunus.ai.construction.Validation.OBSERVATION;

import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;

public sealed interface PreviewObservation
        permits PreviewObservation.Released,
                PreviewObservation.ScanStopped,
                PreviewObservation.Interrupted,
                PreviewObservation.Ended {

    @FunctionalInterface
    interface Scanner {
        PreviewScanResult scan(String suffix, PreviewScanBoundary boundary);
    }

    record Released(long sequence, String text) implements PreviewObservation {
        public Released {
            BuilderLifecycle.require(text, "released preview text", OBSERVATION);
            if (!isPositive(sequence)) {
                throw OBSERVATION.invalid(
                        RefusalRule.INVALID_SEQUENCE, "released preview sequence", "Invalid released preview");
            }
            OBSERVATION.requireCondition(
                    !text.isEmpty(), "released preview text", RefusalRule.NONEMPTY, "Invalid released preview");
        }

        @Override
        public String toString() {
            return "Released[sequence=" + sequence + ", length=" + text.length() + "]";
        }
    }

    record ScanStopped() implements PreviewObservation {}

    record Interrupted() implements PreviewObservation {}

    record Ended() implements PreviewObservation {}
}
