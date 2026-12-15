package org.libprunus.ai.construction;

import static org.libprunus.ai.construction.ConstructionBounds.SHA256_BYTES;
import static org.libprunus.ai.construction.diagnostic.RefusalMessage.NONEMPTY_SUFFIX;
import static org.libprunus.ai.construction.diagnostic.RefusalMessage.NONNEGATIVE_SUFFIX;
import static org.libprunus.ai.construction.diagnostic.RefusalMessage.POSITIVE_SUFFIX;
import static org.libprunus.ai.construction.diagnostic.RefusalMessage.REQUIRED_SUFFIX;
import static org.libprunus.ai.construction.diagnostic.RefusalMessage.subjectMessage;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.libprunus.ai.construction.diagnostic.RefusalMessage;
import org.libprunus.ai.construction.diagnostic.RefusalMessage.FixedMessage;
import org.libprunus.ai.construction.diagnostic.RefusalMessage.SubjectDerived;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@NotApi
public final class Validation {

    static final String BYTE_LENGTH_SUFFIX = " exceeds the byte limit";

    public static final Validation DEFAULT = new Validation(LoggerFactory.getLogger(RuleRefusal.class));
    public static final Validation COST = new Validation(LoggerFactory.getLogger("org.libprunus.ai.cost"));
    public static final Validation USAGE = new Validation(LoggerFactory.getLogger("org.libprunus.ai.usage"));
    public static final Validation WIRE = new Validation(LoggerFactory.getLogger("org.libprunus.ai.wire"));
    public static final Validation OBSERVATION =
            new Validation(LoggerFactory.getLogger("org.libprunus.ai.observation"));
    public static final Validation OUTCOME = new Validation(LoggerFactory.getLogger("org.libprunus.ai.outcome"));

    private final Logger logger;

    private Validation(Logger logger) {
        this.logger = logger;
    }

    public void requireCondition(boolean valid, String subject, RefusalRule rule, String message) {
        if (!valid) {
            throw invalid(rule, subject, message);
        }
    }

    public void requirePositive(long value, String subject) {
        if (!ConstructionBounds.isPositive(value)) {
            throw invalid(RefusalRule.POSITIVE, subject, subjectMessage(subject, POSITIVE_SUFFIX));
        }
    }

    public void requireNonnegative(long value, String subject) {
        if (!ConstructionBounds.isNonnegative(value)) {
            throw invalid(RefusalRule.NONNEGATIVE, subject, subjectMessage(subject, NONNEGATIVE_SUFFIX));
        }
    }

    public <T extends Number & Comparable<T>> T requireNonnegative(T value, String subject, T zero) {
        T supplied = BuilderLifecycle.require(value, subject, this);
        requireNonnegative(supplied.compareTo(zero), subject);
        return supplied;
    }

    public void requireSha256(Bytes value, String subject) {
        if (value.size() != SHA256_BYTES) {
            throw invalid(
                    RefusalRule.CONSTRAINT, subject, subjectMessage(subject, " must be " + SHA256_BYTES + " bytes"));
        }
    }

    public void requireSha256(Bytes value, String subject, String message) {
        requireCondition(value.size() == SHA256_BYTES, subject, RefusalRule.CONSTRAINT, message);
    }

    public void requireNonempty(boolean nonempty, String subject) {
        if (!nonempty) {
            throw invalid(RefusalRule.NONEMPTY, subject, SubjectDerived.INSTANCE, NONEMPTY_SUFFIX);
        }
    }

    public <T> List<T> copyOf(List<T> values, String subject) {
        try {
            return List.copyOf(values);
        } catch (NullPointerException failure) {
            throw refused(RefusalRule.REQUIRED_ENTRY_MISSING, subject, failure);
        }
    }

    public <T> Set<T> copyOf(Set<T> values, String subject) {
        try {
            return Set.copyOf(values);
        } catch (NullPointerException failure) {
            throw refused(RefusalRule.REQUIRED_ENTRY_MISSING, subject, failure);
        }
    }

    public <K, V> Map<K, V> copyOf(Map<K, V> values, String subject) {
        try {
            return Map.copyOf(values);
        } catch (NullPointerException failure) {
            throw refused(RefusalRule.REQUIRED_ENTRY_MISSING, subject, failure);
        }
    }

    public IllegalArgumentException missing(RefusalRule rule, String subject) {
        return missing(rule, subject, Agreement.SINGULAR);
    }

    IllegalArgumentException missing(RefusalRule rule, String subject, Agreement agreement) {
        return invalid(rule, subject, requiredMessage(subject, agreement));
    }

    static String requiredMessage(String subject, Agreement agreement) {
        return subjectMessage(subject, agreement.suffix);
    }

    @NotApi
    public enum Agreement {
        SINGULAR(REQUIRED_SUFFIX),
        PLURAL(" are required");

        private final String suffix;

        Agreement(String suffix) {
            this.suffix = suffix;
        }
    }

    IllegalArgumentException invalid(RefusalRule rule, String subject, RefusalMessage message, String suffix) {
        return invalid(rule, subject, message.forSubject(subject, suffix));
    }

    public IllegalArgumentException invalid(RefusalRule rule, String subject, String message) {
        return refused(rule, subject, new IllegalArgumentException(message));
    }

    public <E extends RuntimeException> E refused(RefusalRule rule, String subject, E exception) {
        return RuleRefusal.refused(logger, rule, subject, exception);
    }

    public void logRefusal(RefusalRule rule, String subject) {
        RuleRefusal.record(logger, rule, subject);
    }

    @NotApi
    public static final class BoundRefusal {

        private final Validation validation;
        private final RefusalRule rule;
        private final RefusalMessage message;

        BoundRefusal(Validation validation, RefusalRule rule, RefusalMessage message) {
            this.validation = validation;
            this.rule = rule;
            this.message = message;
        }

        public static BoundRefusal byteLength(Validation validation) {
            return new BoundRefusal(validation, RefusalRule.LIMIT_EXCEEDED, SubjectDerived.INSTANCE);
        }

        public static BoundRefusal withMessage(Validation validation, RefusalRule rule, String message) {
            return new BoundRefusal(validation, rule, new FixedMessage(message));
        }

        public IllegalArgumentException exceeded(String subject) {
            return validation.invalid(rule, subject, message, BYTE_LENGTH_SUFFIX);
        }
    }
}
