package org.libprunus.ai.construction.diagnostic;

import static org.libprunus.ai.construction.diagnostic.RefusalMessage.DEFAULT_REFUSAL;
import static org.libprunus.ai.construction.diagnostic.RefusalMessage.NONNEGATIVE_SUFFIX;
import static org.libprunus.ai.construction.diagnostic.RefusalMessage.POSITIVE_SUFFIX;
import static org.libprunus.ai.construction.diagnostic.RefusalMessage.REQUIRED_SUFFIX;
import static org.libprunus.ai.construction.diagnostic.RefusalMessage.subjectMessage;

import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.diagnostic.RefusalMessage.FieldDerived;
import org.libprunus.ai.construction.diagnostic.RefusalMessage.FixedMessage;
import org.libprunus.ai.construction.diagnostic.RefusalMessage.Refusal;
import org.libprunus.ai.construction.diagnostic.RefusalMessage.SubjectDerived;
import org.libprunus.ai.logging.RefusalRule;

public final class DurationBounds {

    private static final Duration MAXIMUM_DURATION = Duration.ofNanos(Long.MAX_VALUE);

    private DurationBounds() {}

    public static Duration requireDurationInNanos(
            @Nullable Duration value, String subject, DurationMinimum minimum, DurationDiagnostic diagnostic) {
        if (value == null) {
            throw DEFAULT_REFUSAL.invalid(RefusalRule.REQUIRED, subject, subjectMessage(subject, REQUIRED_SUFFIX));
        }
        requireMinimum(value, subject, minimum, diagnostic);
        if (value.compareTo(MAXIMUM_DURATION) > 0) {
            throw diagnostic.refusal(RefusalRule.NANOSECOND_RANGE, subject, " exceeds the nanosecond range");
        }
        return value;
    }

    public static void requireNonnegative(Duration value, String subject, DurationDiagnostic diagnostic) {
        requireMinimum(value, subject, DurationMinimum.NONNEGATIVE, diagnostic);
    }

    private static void requireMinimum(
            Duration value, String subject, DurationMinimum minimum, DurationDiagnostic diagnostic) {
        if (!minimum.accepts(value)) {
            throw diagnostic.refusal(minimum.rule, subject, minimum.suffix);
        }
    }

    public enum DurationMinimum {
        POSITIVE(RefusalRule.POSITIVE, POSITIVE_SUFFIX),
        NONNEGATIVE(RefusalRule.NONNEGATIVE, NONNEGATIVE_SUFFIX);

        private final RefusalRule rule;
        private final String suffix;

        DurationMinimum(RefusalRule rule, String suffix) {
            this.rule = rule;
            this.suffix = suffix;
        }

        boolean accepts(Duration value) {
            return switch (this) {
                case POSITIVE -> value.isPositive();
                case NONNEGATIVE -> !value.isNegative();
            };
        }
    }

    public static final class DurationDiagnostic {

        public static final DurationDiagnostic SUBJECT_DERIVED = subjectDerived(DEFAULT_REFUSAL);
        private final RefusalMessage message;
        private final Refusal refusal;

        private DurationDiagnostic(RefusalMessage message, Refusal refusal) {
            this.message = message;
            this.refusal = refusal;
        }

        public static DurationDiagnostic subjectDerived(Refusal refusal) {
            return new DurationDiagnostic(SubjectDerived.INSTANCE, refusal);
        }

        public static DurationDiagnostic forField(String field) {
            return new DurationDiagnostic(new FieldDerived(field), DEFAULT_REFUSAL);
        }

        public static DurationDiagnostic fixed(String message) {
            return new DurationDiagnostic(new FixedMessage(message), DEFAULT_REFUSAL);
        }

        IllegalArgumentException refusal(RefusalRule rule, String subject, String suffix) {
            return refusal.invalid(rule, subject, message.forSubject(subject, suffix));
        }
    }
}
