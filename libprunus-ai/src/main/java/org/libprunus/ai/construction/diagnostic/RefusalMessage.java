package org.libprunus.ai.construction.diagnostic;

import java.util.Locale;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;

public sealed interface RefusalMessage {

    String POSITIVE_SUFFIX = " must be positive";
    String NONNEGATIVE_SUFFIX = " must be nonnegative";
    String NONEMPTY_SUFFIX = " must be nonempty";
    String REQUIRED_SUFFIX = " is required";

    Refusal DEFAULT_REFUSAL =
            (rule, subject, message) -> RuleRefusal.refused(rule, subject, new IllegalArgumentException(message));

    String forSubject(String subject, String suffix);

    static String subjectMessage(String subject, String suffix) {
        int first = subject.isEmpty() ? 0 : subject.offsetByCodePoints(0, 1);
        return subject.substring(0, first).toUpperCase(Locale.ROOT) + subject.substring(first) + suffix;
    }

    enum SubjectDerived implements RefusalMessage {
        INSTANCE;

        @Override
        public String forSubject(String subject, String suffix) {
            return subjectMessage(subject, suffix);
        }
    }

    record FieldDerived(String field) implements RefusalMessage {
        @Override
        public String forSubject(String subject, String suffix) {
            return subjectMessage(field, suffix);
        }
    }

    record FixedMessage(String message) implements RefusalMessage {
        @Override
        public String forSubject(String subject, String suffix) {
            return message;
        }
    }

    @FunctionalInterface
    interface Refusal {
        IllegalArgumentException invalid(RefusalRule rule, String subject, String message);
    }
}
