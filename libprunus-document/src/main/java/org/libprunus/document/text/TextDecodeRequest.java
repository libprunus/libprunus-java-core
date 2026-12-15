package org.libprunus.document.text;

import java.io.InputStream;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;

public final class TextDecodeRequest {
    private final InputStream input;
    private final long maximumInputBytes;
    private final int maximumCharacters;
    private final BooleanSupplier cancelled;

    private TextDecodeRequest(Builder builder) {
        if (builder.maximumInputBytes < 0) {
            throw new IllegalArgumentException("maximumInputBytes must be explicitly set and nonnegative");
        }
        if (builder.maximumCharacters < 0) {
            throw new IllegalArgumentException("maximumCharacters must be explicitly set and nonnegative");
        }
        input = Objects.requireNonNull(builder.input, "input");
        maximumInputBytes = builder.maximumInputBytes;
        maximumCharacters = builder.maximumCharacters;
        cancelled = builder.cancelled;
    }

    public static Builder builder() {
        return new Builder();
    }

    InputStream input() {
        return input;
    }

    long maximumInputBytes() {
        return maximumInputBytes;
    }

    int maximumCharacters() {
        return maximumCharacters;
    }

    BooleanSupplier cancelled() {
        return cancelled;
    }

    public static final class Builder {
        private @Nullable InputStream input;
        private long maximumInputBytes = -1;
        private int maximumCharacters = -1;
        private BooleanSupplier cancelled = () -> false;

        private Builder() {}

        public Builder input(InputStream input) {
            this.input = input;
            return this;
        }

        public Builder maximumInputBytes(long limit) {
            this.maximumInputBytes = limit;
            return this;
        }

        public Builder maximumCharacters(int limit) {
            this.maximumCharacters = limit;
            return this;
        }

        public Builder cancelled(BooleanSupplier cancelled) {
            this.cancelled = Objects.requireNonNull(cancelled);
            return this;
        }

        public TextDecodeRequest build() {
            return new TextDecodeRequest(this);
        }
    }
}
