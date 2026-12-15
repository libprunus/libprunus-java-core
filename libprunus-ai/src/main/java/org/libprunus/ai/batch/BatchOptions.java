package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.clock.CallWindow;
import org.libprunus.ai.clock.CancellationSignal;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.protocol.CallPolicy;
import org.libprunus.ai.protocol.CallPolicy.Offered;
import org.libprunus.ai.protocol.TransportSubmission.OriginalAttempt;

public final class BatchOptions {

    private final CallWindow window;
    private final CancellationSignal cancellation;
    private final @Nullable Offered<?> offered;

    private BatchOptions(Builder builder) {
        window = require(builder.window, "batch call window", DEFAULT);
        cancellation = builder.cancellation;
        offered = builder.offered;
    }

    public static Builder builder() {
        return new Builder();
    }

    CallWindow window() {
        return window;
    }

    CancellationSignal cancellation() {
        return cancellation;
    }

    void copyCallValues(OriginalAttempt.Builder attempt) {
        if (offered != null) {
            attempt.callValues(offered);
        }
    }

    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable CallWindow window;
        private CancellationSignal cancellation = CancellationSignal.none();
        private @Nullable Offered<?> offered;

        private Builder() {}

        public Builder window(CallWindow value) {
            window = require(value, "batch call window", DEFAULT);
            return this;
        }

        public Builder cancellation(CancellationSignal value) {
            cancellation = require(value, "cancellation signal", DEFAULT);
            return this;
        }

        public <C, F extends Enum<F> & CallPolicy.Field> Builder callValues(CallPolicy<C, F> policy, C values) {
            offered = new Offered<>(policy, values);
            return this;
        }

        public BatchOptions build() {
            lifecycle.consume(DEFAULT, "batch options");
            return new BatchOptions(this);
        }
    }
}
