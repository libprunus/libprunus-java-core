package org.libprunus.document.text;

import java.io.InputStream;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;

public final class TextExtractionRequest {
    @FunctionalInterface
    public interface CharacterPolicy {
        java.util.List<Integer> flaggedCodePoints(String decodedText);
    }

    private final CharacterPolicy characterPolicy;
    private final boolean keepLayout;
    private final String originalName;
    private final InputStream input;
    private final TextExtractionLimits limits;
    private final BooleanSupplier cancelled;

    private TextExtractionRequest(Builder builder) {
        originalName = Objects.requireNonNull(builder.originalName, "originalName");
        input = Objects.requireNonNull(builder.input, "input");
        limits = Objects.requireNonNull(builder.limits, "limits");
        cancelled = builder.cancelled;
        characterPolicy = builder.characterPolicy;
        keepLayout = builder.keepLayout;
    }

    public static Builder builder() {
        return new Builder();
    }

    boolean keepLayout() {
        return keepLayout;
    }

    CharacterPolicy characterPolicy() {
        return characterPolicy;
    }

    String originalName() {
        return originalName;
    }

    InputStream input() {
        return input;
    }

    TextExtractionLimits limits() {
        return limits;
    }

    BooleanSupplier cancelled() {
        return cancelled;
    }

    public static final class Builder {
        private CharacterPolicy characterPolicy = ignored -> java.util.List.of();
        private boolean keepLayout;
        private @Nullable String originalName;
        private @Nullable InputStream input;
        private @Nullable TextExtractionLimits limits;
        private BooleanSupplier cancelled = () -> false;

        private Builder() {}

        public Builder keepLayout(boolean keepLayout) {
            this.keepLayout = keepLayout;
            return this;
        }

        public Builder characterPolicy(CharacterPolicy policy) {
            characterPolicy = Objects.requireNonNull(policy);
            return this;
        }

        public Builder originalName(String name) {
            this.originalName = name;
            return this;
        }

        public Builder input(InputStream input) {
            this.input = input;
            return this;
        }

        public Builder limits(TextExtractionLimits limits) {
            this.limits = limits;
            return this;
        }

        public Builder cancelled(BooleanSupplier cancelled) {
            this.cancelled = Objects.requireNonNull(cancelled);
            return this;
        }

        public TextExtractionRequest build() {
            return new TextExtractionRequest(this);
        }
    }
}
