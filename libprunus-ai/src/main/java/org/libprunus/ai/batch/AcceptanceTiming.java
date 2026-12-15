package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;

public final class AcceptanceTiming {

    private final Instant acceptedAt;
    private final Instant resultDeadline;

    private AcceptanceTiming(Builder builder) {
        acceptedAt = require(builder.acceptedAt, "accepted at", DEFAULT);
        resultDeadline = require(builder.resultDeadline, "result deadline", DEFAULT);
        DEFAULT.requireCondition(
                resultDeadline.isAfter(acceptedAt),
                "result deadline",
                RefusalRule.WINDOW,
                "Result deadline must be after acceptance");
    }

    public static Builder builder() {
        return new Builder();
    }

    public Instant acceptedAt() {
        return acceptedAt;
    }

    public Instant resultDeadline() {
        return resultDeadline;
    }

    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable Instant acceptedAt;
        private @Nullable Instant resultDeadline;

        private Builder() {}

        public Builder acceptedAt(Instant value) {
            acceptedAt = require(value, "accepted at", DEFAULT);
            return this;
        }

        public Builder resultDeadline(Instant value) {
            resultDeadline = require(value, "result deadline", DEFAULT);
            return this;
        }

        public AcceptanceTiming build() {
            lifecycle.consume(DEFAULT, "acceptance timing");
            return new AcceptanceTiming(this);
        }
    }
}
