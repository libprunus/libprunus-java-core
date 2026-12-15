package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Duration;
import org.libprunus.ai.construction.diagnostic.DurationBounds;
import org.libprunus.ai.construction.diagnostic.DurationBounds.DurationDiagnostic;
import org.libprunus.ai.construction.diagnostic.DurationBounds.DurationMinimum;

public record Reconciliation(Duration duration, ReconciliationStart start) {

    public Reconciliation {
        DurationBounds.requireDurationInNanos(
                duration, "reconciliation duration", DurationMinimum.POSITIVE, DurationDiagnostic.SUBJECT_DERIVED);
        require(start, "reconciliation start", DEFAULT);
    }
}
