package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.ConstructionBounds.isNonnegative;
import static org.libprunus.ai.construction.Validation.OUTCOME;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;

/** A verified zero-based Unicode code-point range in the text before rendering. */
public final class CitationSpan {

    private final int start;
    private final int endExclusive;

    private CitationSpan(Builder builder) {
        start = BuilderLifecycle.require(
                builder.start, "citation span", OUTCOME, "Citation span endpoints are required");
        endExclusive = BuilderLifecycle.require(
                builder.endExclusive, "citation span", OUTCOME, "Citation span endpoints are required");
        if (!isNonnegative(start) || endExclusive <= start) {
            throw OUTCOME.invalid(RefusalRule.RANGE, "citation span", "Invalid citation span");
        }
    }

    @NotApi
    public static Builder builder() {
        return new Builder();
    }

    public int start() {
        return start;
    }

    public int endExclusive() {
        return endExclusive;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof CitationSpan value && start == value.start && endExclusive == value.endExclusive;
    }

    @Override
    public int hashCode() {
        return 31 * start + endExclusive;
    }

    @NotApi
    public static final class Builder {

        private @Nullable Integer start;
        private @Nullable Integer endExclusive;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();

        private Builder() {}

        public Builder start(int value) {
            start = value;
            return this;
        }

        public Builder endExclusive(int value) {
            endExclusive = value;
            return this;
        }

        public CitationSpan build() {
            lifecycle.consume(OUTCOME, "citation span");
            return new CitationSpan(this);
        }
    }
}
