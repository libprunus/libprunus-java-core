package org.libprunus.document.word.template;

import org.libprunus.document.markdown.MarkdownSource;

final class WordPreparationAllowance {
    public enum Counter {
        TEMPLATE_BYTES,
        EXPANDED_INPUT_BYTES,
        PLAN_UNITS,
        PLANNED_XML_UTF8_BYTES,
        MARKDOWN_SOURCE_CHARACTERS
    }

    public enum Bound {
        INDIVIDUAL,
        BATCH;

        static Bound binding(long batchRemaining, long individualRemaining) {
            return MarkdownSource.SectionBound.binding(batchRemaining, individualRemaining)
                            == MarkdownSource.SectionBound.BATCH
                    ? BATCH
                    : INDIVIDUAL;
        }
    }

    private final long[] remaining;

    private WordPreparationAllowance(Builder builder) {
        remaining = builder.remaining.clone();
    }

    public static Builder builder() {
        return new Builder();
    }

    long remaining(Counter counter) {
        return remaining[counter.ordinal()];
    }

    public static final class Builder {
        private final long[] remaining = new long[Counter.values().length];

        private Builder() {
            java.util.Arrays.fill(remaining, Long.MAX_VALUE);
        }

        private Builder set(Counter counter, long value) {
            if (value < 0) throw new IllegalArgumentException("Negative Word preparation allowance");
            remaining[counter.ordinal()] = value;
            return this;
        }

        public Builder templateBytes(long value) {
            return set(Counter.TEMPLATE_BYTES, value);
        }

        public Builder expandedInputBytes(long value) {
            return set(Counter.EXPANDED_INPUT_BYTES, value);
        }

        public Builder planUnits(long value) {
            return set(Counter.PLAN_UNITS, value);
        }

        public Builder plannedXmlUtf8Bytes(long value) {
            return set(Counter.PLANNED_XML_UTF8_BYTES, value);
        }

        public Builder markdownSourceCharacters(long value) {
            return set(Counter.MARKDOWN_SOURCE_CHARACTERS, value);
        }

        public WordPreparationAllowance build() {
            return new WordPreparationAllowance(this);
        }
    }
}
