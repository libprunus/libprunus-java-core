package org.libprunus.document.text;

import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.rendering.MarkdownLimits;
import org.libprunus.document.word.inspection.WordLimits;

public final class TextExtractionLimits {
    static final int DOCUMENT_INPUT_BYTES = 16 * 1024 * 1024;

    private final long maximumInputBytes;
    private final int maximumOutputBytes;
    private final MarkdownLimits markdown;
    private final WordLimits word;

    private TextExtractionLimits(Builder builder) {
        if (builder.maximumInputBytes < 0) {
            throw new IllegalArgumentException("maximumInputBytes must be explicitly set and nonnegative");
        }
        if (builder.maximumOutputBytes < 0) {
            throw new IllegalArgumentException("maximumOutputBytes must be explicitly set and nonnegative");
        }
        maximumInputBytes = Math.min(builder.maximumInputBytes, DOCUMENT_INPUT_BYTES);
        maximumOutputBytes = builder.maximumOutputBytes;
        markdown = Objects.requireNonNull(builder.markdown, "markdown");
        word = Objects.requireNonNull(builder.word, "word");
    }

    public static Builder builder() {
        return new Builder();
    }

    long maximumInputBytes() {
        return maximumInputBytes;
    }

    int maximumOutputBytes() {
        return maximumOutputBytes;
    }

    MarkdownLimits markdown() {
        return markdown;
    }

    WordLimits word() {
        return word;
    }

    public static final class Builder {
        private long maximumInputBytes = -1;
        private int maximumOutputBytes = -1;
        private @Nullable MarkdownLimits markdown;
        private @Nullable WordLimits word;

        private Builder() {}

        public Builder maximumInputBytes(long limit) {
            this.maximumInputBytes = limit;
            return this;
        }

        public Builder maximumOutputBytes(int limit) {
            this.maximumOutputBytes = limit;
            return this;
        }

        public Builder markdown(MarkdownLimits limits) {
            this.markdown = limits;
            return this;
        }

        public Builder word(WordLimits limits) {
            this.word = limits;
            return this;
        }

        public TextExtractionLimits build() {
            return new TextExtractionLimits(this);
        }
    }
}
