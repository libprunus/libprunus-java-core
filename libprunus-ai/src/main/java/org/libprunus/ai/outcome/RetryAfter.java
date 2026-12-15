package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.Validation.OUTCOME;

import java.time.Duration;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.diagnostic.DurationBounds;
import org.libprunus.ai.construction.diagnostic.DurationBounds.DurationDiagnostic;

public sealed interface RetryAfter
        permits RetryAfter.Valid, RetryAfter.Missing, RetryAfter.Invalid, RetryAfter.TooLarge {

    record Valid(Duration value) implements RetryAfter {
        private static final DurationDiagnostic RETRY_DELAY = DurationDiagnostic.subjectDerived(OUTCOME::invalid);

        public Valid {
            BuilderLifecycle.require(value, "retry delay", OUTCOME);
            DurationBounds.requireNonnegative(value, "retry delay", RETRY_DELAY);
        }
    }

    record Missing() implements RetryAfter {}

    record Invalid() implements RetryAfter {}

    record TooLarge(RetryDelayOriginal original) implements RetryAfter {
        public TooLarge {
            BuilderLifecycle.require(original, "original retry delay", OUTCOME);
        }
    }
}
