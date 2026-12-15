package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Duration;
import org.libprunus.ai.construction.diagnostic.DurationBounds;
import org.libprunus.ai.construction.diagnostic.DurationBounds.DurationDiagnostic;
import org.libprunus.ai.construction.diagnostic.DurationBounds.DurationMinimum;

/**
 * @param maximumMembers the maximum number of batch members
 * @param resultWindow the window for retrieving accepted batch results
 */
public record BatchLimits(int maximumMembers, Duration resultWindow) {

    public BatchLimits {
        require(resultWindow, "batch result window", DEFAULT);
        DEFAULT.requirePositive(maximumMembers, "maximum batch members");
        DurationBounds.requireDurationInNanos(
                resultWindow, "batch result window", DurationMinimum.POSITIVE, DurationDiagnostic.SUBJECT_DERIVED);
    }
}
