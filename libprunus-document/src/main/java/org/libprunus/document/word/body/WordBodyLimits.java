package org.libprunus.document.word.body;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.libprunus.document.DocumentLimits;
import org.libprunus.document.word.inspection.WordLimits;

public final class WordBodyLimits {
    final int depth;
    final long nodes;
    final int outputBytes;
    private final BooleanSupplier cancelled;

    private WordBodyLimits(Builder builder) {
        depth = builder.depth;
        nodes = builder.nodes;
        outputBytes = builder.outputBytes;
        cancelled = builder.cancelled;
        if (depth < 0 || nodes < 0 || outputBytes < 0) {
            throw new IllegalArgumentException("Word body limits must be nonnegative");
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    boolean stopped() {
        return Thread.currentThread().isInterrupted() || cancelled.getAsBoolean();
    }

    public static final class Builder {
        private int depth = WordLimits.DEFAULT_XML_DEPTH;
        private long nodes = WordLimits.DEFAULT_XML_NODES;
        private int outputBytes = DocumentLimits.DEFAULT_OUTPUT_BYTES;
        private BooleanSupplier cancelled = () -> false;

        private Builder() {}

        public Builder maximumDepth(int limit) {
            depth = limit;
            return this;
        }

        public Builder maximumNodes(long limit) {
            nodes = limit;
            return this;
        }

        public Builder maximumOutputBytes(int limit) {
            outputBytes = limit;
            return this;
        }

        public Builder cancelled(BooleanSupplier stop) {
            cancelled = Objects.requireNonNull(stop);
            return this;
        }

        public WordBodyLimits build() {
            return new WordBodyLimits(this);
        }
    }
}
