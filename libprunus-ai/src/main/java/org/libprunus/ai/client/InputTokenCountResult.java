package org.libprunus.ai.client;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Optional;
import java.util.concurrent.CompletionStage;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.outcome.HandoffEvidence;
import org.libprunus.ai.outcome.InputTokenCountOutcome;
import org.libprunus.ai.outcome.TransportEvidence;
import org.libprunus.ai.routing.FirstWriteFact;

public final class InputTokenCountResult {
    private final ExchangeTrace trace;

    public ExchangeTrace exchangeTrace() {
        return trace;
    }

    private final ExchangeId exchange;
    private final DestinationBinding destination;
    private final Optional<String> path;
    private final InputTokenCountOutcome outcome;
    private final HandoffEvidence handoff;
    private final TransportEvidence evidence;
    private final CompletionStage<Optional<FirstWriteFact>> lateFirstWrite;

    private InputTokenCountResult(Builder builder) {
        trace = builder.trace;
        exchange = require(builder.exchange, "count exchange", DEFAULT);
        destination = require(builder.destination, "count destination", DEFAULT);
        path = Optional.ofNullable(builder.path);
        outcome = require(builder.outcome, "count outcome", DEFAULT);
        handoff = require(builder.handoff, "count handoff", DEFAULT);
        evidence = require(builder.evidence, "count evidence", DEFAULT);
        lateFirstWrite = require(builder.lateFirstWrite, "late first write", DEFAULT);
    }

    static Builder builder() {
        return new Builder();
    }

    public ExchangeId exchange() {
        return exchange;
    }

    public DestinationBinding destination() {
        return destination;
    }

    /** Absent when the exchange never bound the count operation. */
    public Optional<String> path() {
        return path;
    }

    public InputTokenCountOutcome outcome() {
        return outcome;
    }

    public HandoffEvidence handoff() {
        return handoff;
    }

    public TransportEvidence evidence() {
        return evidence;
    }

    public CompletionStage<Optional<FirstWriteFact>> lateFirstWrite() {
        return lateFirstWrite;
    }

    static final class Builder {
        private @Nullable ExchangeId exchange;
        private @Nullable DestinationBinding destination;
        private @Nullable String path;
        private @Nullable InputTokenCountOutcome outcome;
        private @Nullable HandoffEvidence handoff;
        private @Nullable TransportEvidence evidence;
        private @Nullable CompletionStage<Optional<FirstWriteFact>> lateFirstWrite;

        private ExchangeTrace trace =
                ExchangeTrace.withoutLedger(ExchangeTrace.Stage.LOCAL_OPENING, ExchangeTrace.End.PROVED_STOP);

        private Builder() {}

        Builder trace(ExchangeTrace value) {
            trace = value;
            return this;
        }

        Builder exchange(ExchangeId value) {
            exchange = value;
            return this;
        }

        Builder destination(DestinationBinding value) {
            destination = value;
            return this;
        }

        Builder path(@Nullable String value) {
            path = value;
            return this;
        }

        Builder outcome(InputTokenCountOutcome value) {
            outcome = value;
            return this;
        }

        Builder handoff(HandoffEvidence value) {
            handoff = value;
            return this;
        }

        Builder evidence(TransportEvidence value) {
            evidence = value;
            return this;
        }

        Builder lateFirstWrite(CompletionStage<Optional<FirstWriteFact>> value) {
            lateFirstWrite = value;
            return this;
        }

        InputTokenCountResult build() {
            return new InputTokenCountResult(this);
        }
    }
}
