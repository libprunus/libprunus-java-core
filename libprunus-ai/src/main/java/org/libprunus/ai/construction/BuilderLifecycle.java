package org.libprunus.ai.construction;

import java.util.Optional;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.Validation.Agreement;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;

@NotApi
public final class BuilderLifecycle {

    public static final String NULL_FIELD_MESSAGE_SUFFIX = " fields must be non-null";

    private boolean spent;

    public BuilderLifecycle() {}

    public void consume(Validation validation, String subject) {
        requireOpen(validation, subject);
        spent = true;
    }

    public void requireOpen(Validation validation, String subject) {
        if (spent) {
            throw validation.refused(
                    RefusalRule.BUILDER_LIFECYCLE,
                    subject,
                    new IllegalStateException("The builder has already been used"));
        }
    }

    public static <T extends @Nullable Object> @NonNull T require(T value, String subject, Validation validation) {
        return require(value, subject, validation, Agreement.SINGULAR);
    }

    public static <T extends @Nullable Object> @NonNull T require(
            T value, String subject, Validation validation, Agreement agreement) {
        if (value == null) {
            throw validation.missing(RefusalRule.REQUIRED, subject, agreement);
        }
        return value;
    }

    public static <T extends @Nullable Object> @NonNull T require(
            T value, String subject, Validation validation, String message) {
        if (value == null) {
            throw missing(subject, validation, message);
        }
        return value;
    }

    public static <T> T requireValue(Optional<T> value, String subject, Validation validation, String message) {
        if (value.isEmpty()) {
            throw missing(subject, validation, message);
        }
        return value.get();
    }

    public static <T> T requireValue(Optional<T> value, String subject, Validation validation) {
        return requireValue(value, subject, validation, Agreement.SINGULAR);
    }

    public static <T> T requireValue(Optional<T> value, String subject, Validation validation, Agreement agreement) {
        if (value.isEmpty()) {
            throw validation.missing(RefusalRule.REQUIRED, subject, agreement);
        }
        return value.get();
    }

    public static void require(boolean present, String subject, Validation validation, String message) {
        if (!present) {
            throw missing(subject, validation, message);
        }
    }

    public static void require(boolean present, String subject, Validation validation) {
        require(present, subject, validation, Agreement.SINGULAR);
    }

    public static void require(boolean present, String subject, Validation validation, Agreement agreement) {
        if (!present) {
            throw validation.missing(RefusalRule.REQUIRED, subject, agreement);
        }
    }

    private static IllegalArgumentException missing(String subject, Validation validation, String message) {
        return validation.invalid(RefusalRule.REQUIRED, subject, message);
    }

    public static <T extends @Nullable Object> Optional<@NonNull T> supplied(T value, String subject, String message) {
        return Optional.of(require(value, subject, Validation.DEFAULT, message));
    }
}
