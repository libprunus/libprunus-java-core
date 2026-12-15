package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;

public final class ReadReservation {

    private final ReadAttemptId attempt;
    private final ReadPermitId permit;
    private final ReadFenceId fence;
    private final RetrievalLimit limit;

    private ReadReservation(Builder builder) {
        attempt = require(builder.attempt, "attempt", DEFAULT);
        permit = require(builder.permit, "permit", DEFAULT);
        fence = require(builder.fence, "fence", DEFAULT);
        limit = require(builder.limit, "limit", DEFAULT);
    }

    public static Builder builder() {
        return new Builder();
    }

    public ReadAttemptId attempt() {
        return attempt;
    }

    public ReadPermitId permit() {
        return permit;
    }

    public ReadFenceId fence() {
        return fence;
    }

    public RetrievalLimit limit() {
        return limit;
    }

    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable ReadAttemptId attempt;
        private @Nullable ReadPermitId permit;
        private @Nullable ReadFenceId fence;
        private @Nullable RetrievalLimit limit;

        private Builder() {}

        public Builder attempt(ReadAttemptId value) {
            attempt = require(value, "attempt", DEFAULT);
            return this;
        }

        public Builder permit(ReadPermitId value) {
            permit = require(value, "permit", DEFAULT);
            return this;
        }

        public Builder fence(ReadFenceId value) {
            fence = require(value, "fence", DEFAULT);
            return this;
        }

        public Builder limit(RetrievalLimit value) {
            limit = require(value, "limit", DEFAULT);
            return this;
        }

        public ReadReservation build() {
            lifecycle.consume(DEFAULT, "read reservation");
            return new ReadReservation(this);
        }
    }
}
