package org.libprunus.ai.protocol;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.OUTCOME;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.ai.outcome.HandoffEvidence;
import org.libprunus.ai.outcome.HandoffStopReason;
import org.libprunus.ai.outcome.ReceivedHeader;
import org.libprunus.ai.outcome.ReceivedHeaders;
import org.libprunus.ai.outcome.RedirectResponse;
import org.libprunus.ai.outcome.RetryAfter;
import org.libprunus.ai.outcome.TransportEvidence;
import org.libprunus.ai.routing.FirstWriteFact;
import org.libprunus.ai.wire.ReceiveBoundary;
import org.libprunus.ai.wire.ReceiveBoundary.ReceivedRecord;
import org.libprunus.ai.wire.ReceiveBoundary.RecordDisposition;
import org.libprunus.core.annotation.NotApi;

@NotApi
public interface TransportExchange extends AutoCloseable {

    @NotApi
    interface ResponseSink {

        @NotApi
        RecordDisposition head(ResponseHead head);

        @NotApi
        RecordDisposition record(ReceivedRecord record);

        @NotApi
        default ReceiveBoundary.Format framing(ResponseHead head, ReceiveBoundary.Format requested) {
            return requested;
        }
    }

    CompletionStage<Result> completion();

    @Override
    void close();

    @NotApi
    final class ResponseHead {

        private final int status;
        private final List<ReceivedHeader> headers;
        private final Instant observedAt;
        private final Optional<RetryAfter> retryAfter;

        private ResponseHead(Builder builder) {
            OUTCOME.requireCondition(
                    TransportEvidence.isValidStatus(builder.status),
                    "response status",
                    RefusalRule.RANGE,
                    "Invalid HTTP response status");
            status = builder.status;
            headers = require(builder.headers, "received headers", OUTCOME).fields();
            observedAt = require(builder.observedAt, "response observation time", OUTCOME);
            retryAfter = Optional.ofNullable(builder.retryAfter);
        }

        public static Builder builder(ConstructionBounds bounds) {
            require(bounds, "construction bounds", OUTCOME);
            return new Builder();
        }

        public int status() {
            return status;
        }

        public List<ReceivedHeader> headers() {
            return headers;
        }

        public Instant observedAt() {
            return observedAt;
        }

        public Optional<RetryAfter> retryAfter() {
            return retryAfter;
        }

        @NotApi
        public static final class Builder {

            private final BuilderLifecycle lifecycle = new BuilderLifecycle();
            private int status;
            private @Nullable ReceivedHeaders headers;
            private @Nullable Instant observedAt;
            private @Nullable RetryAfter retryAfter;

            private Builder() {}

            public Builder status(int value) {
                status = value;
                return this;
            }

            public Builder headers(ReceivedHeaders value) {
                headers = require(value, "received headers", OUTCOME);
                return this;
            }

            public Builder observedAt(Instant value) {
                observedAt = require(value, "response observation time", OUTCOME);
                return this;
            }

            public Builder retryAfter(RetryAfter value) {
                retryAfter = require(value, "retry-after evidence", OUTCOME);
                return this;
            }

            public ResponseHead build() {
                lifecycle.consume(OUTCOME, "response head");
                return new ResponseHead(this);
            }
        }
    }

    @NotApi
    enum Interruption {
        DEADLINE,
        CANCELLED
    }

    @NotApi
    enum ReceiveStop {
        VERIFIED_EOF,
        BUDGET_STOP
    }

    @NotApi
    enum NotStartedReason {
        START_WINDOW_CLOSED,
        TOTAL_WINDOW_CLOSED,
        ATTEMPT_CLOSED,
        ATTEMPT_UNAVAILABLE
    }

    @NotApi
    sealed interface Result permits Received, Redirected, NotStarted, StoppedBeforeHandoff, Uncertain {

        static ResultBuilder builder(TransportSubmission.OriginalAttempt original) {
            return new ResultBuilder(require(original, "original attempt", OUTCOME));
        }

        boolean belongsTo(TransportSubmission.OriginalAttempt attempt);

        ExchangeId exchange();

        HandoffEvidence handoff();

        TransportEvidence evidence();

        boolean executeEntered();

        Optional<Instant> notAfter();

        long wireBytesAdmitted();

        long decodedBytesAdmitted();

        int recordsAdmitted();

        Optional<ReceiveStop> receiveStop();

        Optional<ReceiveBoundary.Limit> limit();

        boolean hasLedger();

        Optional<Interruption> interruption();
    }

    @NotApi
    final class ResultBuilder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private final TransportSubmission.OriginalAttempt original;
        final ExchangeId exchange;
        final Optional<Instant> notAfter;
        HandoffEvidence handoff = new HandoffEvidence.Unproven();
        TransportEvidence evidence = TransportEvidence.builder().build();
        boolean executeEntered;
        long wireBytes;
        long decodedBytes;
        int records;
        boolean hasLedger;
        Optional<ReceiveBoundary.Limit> limit = Optional.empty();
        Optional<Interruption> interruption = Optional.empty();

        public ResultBuilder limit(ReceiveBoundary.Limit value) {
            limit = Optional.of(value);
            return this;
        }

        public ResultBuilder interrupted(Interruption value) {
            interruption = Optional.of(value);
            return this;
        }

        @Nullable
        ReceiveStop receiveStop;

        private ResultBuilder(TransportSubmission.OriginalAttempt original) {
            this.original = original;
            exchange = original.exchange();
            notAfter = original.notAfter();
        }

        public ResultBuilder handoff(HandoffEvidence value) {
            handoff = require(value, "handoff evidence", OUTCOME);
            return this;
        }

        public ResultBuilder evidence(TransportEvidence value) {
            evidence = require(value, "transport evidence", OUTCOME);
            return this;
        }

        public ResultBuilder executeEntered() {
            executeEntered = true;
            return this;
        }

        @NotApi
        public ResultBuilder receiveLedger(ReceiveBoundary boundary) {
            hasLedger = true;
            limit = boundary.limit().or(() -> limit);
            wireBytes = boundary.wireBytesAdmitted();
            decodedBytes = boundary.decodedBytesAdmitted();
            records = boundary.recordsAdmitted();
            receiveStop = switch (boundary.state()) {
                case ENDED -> ReceiveStop.VERIFIED_EOF;
                case RECEIVE_LIMIT -> ReceiveStop.BUDGET_STOP;
                case OPEN, STOPPED, RESPONSE_INVALID -> null;
            };
            return this;
        }

        public Received received() {
            lifecycle.consume(OUTCOME, "transport result");
            return new Received(this);
        }

        public Redirected redirected(RedirectResponse value) {
            lifecycle.consume(OUTCOME, "transport result");
            return new Redirected(this, require(value, "redirect response", OUTCOME));
        }

        public NotStarted notStarted(NotStartedReason reason) {
            lifecycle.consume(OUTCOME, "transport result");
            return new NotStarted(this, require(reason, "start stop reason", OUTCOME));
        }

        public StoppedBeforeHandoff mismatchedReservation() {
            return RuleRefusal.refused(
                    RefusalRule.RESERVATION_MISMATCH, "send ticket", stoppedBeforeHandoff(HandoffStopReason.ADMISSION));
        }

        public StoppedBeforeHandoff stoppedBeforeHandoff(HandoffStopReason reason) {
            lifecycle.consume(OUTCOME, "transport result");
            return new StoppedBeforeHandoff(this, require(reason, "handoff stop reason", OUTCOME));
        }

        public Uncertain uncertain() {
            lifecycle.consume(OUTCOME, "transport result");
            return new Uncertain(this, Uncertain.NO_LATE_FIRST_WRITE);
        }

        public Uncertain uncertain(CompletableFuture<Optional<FirstWriteFact>> lateFirstWrite) {
            lifecycle.consume(OUTCOME, "transport result");
            return new Uncertain(
                    this,
                    require(lateFirstWrite, "late first-write observation", OUTCOME)
                            .minimalCompletionStage());
        }

        private abstract static sealed class OriginalResult extends TransportResultFacts
                permits Received, Redirected, NotStarted, StoppedBeforeHandoff, Uncertain {

            private final TransportSubmission.OriginalAttempt original;

            private OriginalResult(ResultBuilder builder) {
                super(builder);
                original = builder.original;
            }

            @NotApi
            public final boolean belongsTo(TransportSubmission.OriginalAttempt attempt) {
                return original == attempt;
            }
        }
    }

    @NotApi
    final class Received extends ResultBuilder.OriginalResult implements Result {
        private Received(ResultBuilder builder) {
            super(builder);
        }
    }

    @NotApi
    final class Redirected extends ResultBuilder.OriginalResult implements Result {

        private final RedirectResponse redirect;

        private Redirected(ResultBuilder builder, RedirectResponse redirect) {
            super(builder);
            this.redirect = redirect;
        }

        public RedirectResponse redirect() {
            return redirect;
        }
    }

    @NotApi
    final class NotStarted extends ResultBuilder.OriginalResult implements Result {

        private final NotStartedReason reason;

        private NotStarted(ResultBuilder builder, NotStartedReason reason) {
            super(builder);
            this.reason = reason;
        }

        public NotStartedReason reason() {
            return reason;
        }
    }

    @NotApi
    final class StoppedBeforeHandoff extends ResultBuilder.OriginalResult implements Result {

        private final HandoffStopReason reason;

        private StoppedBeforeHandoff(ResultBuilder builder, HandoffStopReason reason) {
            super(builder);
            this.reason = reason;
        }

        public HandoffStopReason reason() {
            return reason;
        }
    }

    @NotApi
    final class Uncertain extends ResultBuilder.OriginalResult implements Result {

        private static final CompletionStage<Optional<FirstWriteFact>> NO_LATE_FIRST_WRITE =
                CompletableFuture.completedStage(Optional.empty());

        private final CompletionStage<Optional<FirstWriteFact>> lateFirstWrite;

        private Uncertain(ResultBuilder builder, CompletionStage<Optional<FirstWriteFact>> lateFirstWrite) {
            super(builder);
            this.lateFirstWrite = lateFirstWrite;
        }

        public CompletionStage<Optional<FirstWriteFact>> lateFirstWrite() {
            return lateFirstWrite;
        }
    }
}
