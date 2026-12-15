package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.OUTCOME;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.core.annotation.NotApi;

public final class ReportedCitationOffsets {

    private final int start;
    private final int end;

    private ReportedCitationOffsets(Builder builder) {
        start = BuilderLifecycle.require(builder.start, "reported citation offsets", OUTCOME, PLURAL);
        end = BuilderLifecycle.require(builder.end, "reported citation offsets", OUTCOME, PLURAL);
    }

    @NotApi
    public static Builder builder() {
        return new Builder();
    }

    public int start() {
        return start;
    }

    public int end() {
        return end;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof ReportedCitationOffsets value && start == value.start && end == value.end;
    }

    @Override
    public int hashCode() {
        return 31 * start + end;
    }

    @NotApi
    public static final class Builder {

        private @Nullable Integer start;
        private @Nullable Integer end;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();

        private Builder() {}

        public Builder start(int value) {
            start = value;
            return this;
        }

        public Builder end(int value) {
            end = value;
            return this;
        }

        public ReportedCitationOffsets build() {
            lifecycle.consume(OUTCOME, "reported citation offsets");
            return new ReportedCitationOffsets(this);
        }
    }
}
