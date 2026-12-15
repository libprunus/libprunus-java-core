package org.libprunus.ai.client;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Optional;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.clock.CallWindow;
import org.libprunus.ai.clock.CancellationSignal;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.observation.SearchObserver;
import org.libprunus.ai.outcome.ReportedUrl;
import org.libprunus.ai.protocol.CallPolicy;
import org.libprunus.ai.protocol.CallPolicy.Offered;
import org.libprunus.ai.protocol.ConnectionAuthorization;
import org.libprunus.ai.protocol.TransportSubmission.OriginalAttempt;

public final class SendOptions {
    public enum Capacity {
        IMMEDIATE,
        WAIT
    }

    public enum Start {
        ALLOW,
        CLOSED,
        UNAVAILABLE
    }

    public interface Attempt {
        ExchangeId exchange();

        Start consume();
    }

    final Optional<ConnectionAuthorization> authorization;
    final Capacity capacity;
    final long captureBytes;
    private final CallWindow window;
    private final CancellationSignal cancellation;
    private final Optional<Attempt> attempt;
    final Optional<PreviewOptions> preview;
    final Optional<SearchObserver> search;
    final Predicate<ReportedUrl.Value> citationDestination;
    private final @Nullable Offered<?> offered;

    private SendOptions(Builder builder) {
        authorization = Optional.ofNullable(builder.authorization);
        capacity = builder.capacity;
        captureBytes = builder.captureBytes;
        window = require(builder.window, "original call window", DEFAULT);
        cancellation = builder.cancellation;
        attempt = Optional.ofNullable(builder.attempt);
        preview = Optional.ofNullable(builder.preview);
        search = Optional.ofNullable(builder.search);
        citationDestination = builder.citationDestination;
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

    public Optional<Attempt> attempt() {
        return attempt;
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
        private @Nullable Attempt attempt;
        private @Nullable PreviewOptions preview;
        private @Nullable SearchObserver search;
        private Predicate<ReportedUrl.Value> citationDestination = ignored -> false;
        private @Nullable Offered<?> offered;

        private long captureBytes = Long.MAX_VALUE;

        public Builder captureBytes(long bytes) {
            DEFAULT.requireNonnegative(bytes, "response capture bytes");
            captureBytes = bytes;
            return this;
        }

        private Capacity capacity = Capacity.IMMEDIATE;

        private @Nullable ConnectionAuthorization authorization;

        private Builder() {}

        public Builder connectionAuthorization(ConnectionAuthorization value) {
            authorization = require(value, "connection authorization", DEFAULT);
            return this;
        }

        public Builder capacity(Capacity value) {
            capacity = require(value, "capacity policy", DEFAULT);
            return this;
        }

        public Builder window(CallWindow value) {
            window = require(value, "original call window", DEFAULT);
            return this;
        }

        public Builder cancellation(CancellationSignal value) {
            cancellation = require(value, "cancellation", DEFAULT);
            return this;
        }

        public Builder preview(PreviewOptions value) {
            preview = require(value, "preview options", DEFAULT, PLURAL);
            return this;
        }

        public Builder searchObserver(SearchObserver value) {
            search = require(value, "search observer", DEFAULT);
            return this;
        }

        public Builder citationDestination(Predicate<ReportedUrl.Value> value) {
            citationDestination = require(value, "citation destination decision", DEFAULT);
            return this;
        }

        public Builder attempt(Attempt value) {
            attempt = require(value, "original attempt", DEFAULT);
            return this;
        }

        public <C, F extends Enum<F> & CallPolicy.Field> Builder callValues(CallPolicy<C, F> policy, C values) {
            offered = new Offered<>(policy, values);
            return this;
        }

        public SendOptions build() {
            lifecycle.consume(DEFAULT, "send options");
            return new SendOptions(this);
        }
    }
}
