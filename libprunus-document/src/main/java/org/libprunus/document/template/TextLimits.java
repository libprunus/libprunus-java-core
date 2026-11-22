package org.libprunus.document.template;

public final class TextLimits {
    private final int maximumOutputBytes;

    private TextLimits(Builder builder) {
        if (builder.maximumOutputBytes < 1) {
            throw new IllegalArgumentException("Text limits must be positive");
        }
        this.maximumOutputBytes = builder.maximumOutputBytes;
    }

    public static Builder builder() {
        return new Builder();
    }

    int maximumOutputBytes() {
        return maximumOutputBytes;
    }

    public static final class Builder {
        private int maximumOutputBytes;

        private Builder() {}

        public Builder maximumOutputBytes(int maximumOutputBytes) {
            this.maximumOutputBytes = maximumOutputBytes;
            return this;
        }

        public TextLimits build() {
            return new TextLimits(this);
        }
    }
}
