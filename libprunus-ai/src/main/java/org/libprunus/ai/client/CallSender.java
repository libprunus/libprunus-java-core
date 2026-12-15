package org.libprunus.ai.client;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.lang.invoke.MethodHandles;
import java.time.Clock;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.libprunus.ai.admission.AdmissionOperation;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.catalog.RouteConstraints;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.outcome.CallOutcome;
import org.libprunus.ai.outcome.HandoffEvidence;
import org.libprunus.ai.outcome.HandoffStopReason;
import org.libprunus.ai.outcome.ObservationProblem;
import org.libprunus.ai.outcome.OriginalObservations;
import org.libprunus.ai.outcome.RedirectResponse;
import org.libprunus.ai.outcome.TransportEvidence;
import org.libprunus.ai.protocol.ProtocolTransport;
import org.libprunus.ai.protocol.SingleCallDecoder;
import org.libprunus.ai.protocol.TransportExchange;
import org.libprunus.ai.protocol.TransportSubmission;
import org.libprunus.ai.request.Generation;
import org.libprunus.ai.request.SearchRequest;
import org.libprunus.ai.routing.FirstWriteFact;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.ai.wire.ReceiveBoundary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class CallSender {
    private static final Logger LOGGER = LoggerFactory.getLogger(CallSender.class);
    private static final OriginalObservations.Sender OBSERVATIONS =
            OriginalObservations.forSender(MethodHandles.lookup());
    static final CompletionStage<Optional<FirstWriteFact>> NO_LATE_WRITE =
            CompletableFuture.completedStage(Optional.empty());

    private volatile boolean closed;
    private final ProtocolTransport transport;
    private final Clock clock;
    private final ObservationDelivery observers;
    private final ConstructionBounds bounds;

    CallSender(ProtocolTransport transport, Clock clock, ConstructionBounds bounds, ObservationDelivery observers) {
        this.transport = transport;
        this.clock = clock;
        this.observers = observers;
        this.bounds = bounds;
    }

    void stopAdmission() {
        closed = true;
    }

    CallResult send(FrozenCall call, SendOptions options) {
        var identity = identity(options);
        if (!call.claim()) {
            return new SingleFlow(call, identity, options, null, observers)
                    .stopped(HandoffStopReason.ADMISSION, new HandoffEvidence.Unproven(), localEvidence());
        }
        var original = attempt(call, identity, AdmissionOperation.SINGLE, call.request(), options);
        return run(new SingleFlow(call, identity, options, original, observers), call, original, options);
    }

    InputTokenCountPreparation prepareCount(FrozenCall call) {
        return call.prepareCount(bounds);
    }

    InputTokenCountResult count(FrozenCall call, SendOptions options) {
        var identity = identity(options);
        return switch (prepareCount(call)) {
            case InputTokenCountPreparation.Refused refused -> CountFlow.local(call, identity, refused.problem());
            case InputTokenCountPreparation.Prepared prepared -> {
                var original =
                        attempt(call, identity, AdmissionOperation.INPUT_TOKEN_COUNT, prepared.original(), options);
                yield run(new CountFlow(identity, original, prepared), call, original, options);
            }
        };
    }

    private static ExchangeId identity(SendOptions options) {
        return options.attempt()
                .map(attempt -> require(attempt.exchange(), "original exchange", DEFAULT))
                .orElseGet(() -> new ExchangeId(UUID.randomUUID().toString()));
    }

    private TransportSubmission.OriginalAttempt attempt(
            FrozenCall call,
            ExchangeId identity,
            AdmissionOperation operation,
            FrozenRequest request,
            SendOptions options) {
        var builder = TransportSubmission.OriginalAttempt.builder(bounds)
                .exchange(identity)
                .model(call.description().registration().identity().key())
                .route(call.decoding().route())
                .operation(operation)
                .destination(call.description().destination())
                .request(request)
                .window(options.window())
                .cancellation(options.cancellation())
                .retryAfterInspection(TransportSubmission.RetryAfterInspection.INSPECT);
        call.notAfter().ifPresent(builder::notAfter);
        options.attempt()
                .ifPresent(attempt -> builder.preExecute(() -> switch (attempt.consume()) {
                    case ALLOW -> TransportSubmission.PreExecuteDecision.ALLOW;
                    case CLOSED -> TransportSubmission.PreExecuteDecision.CLOSED;
                    case UNAVAILABLE -> TransportSubmission.PreExecuteDecision.UNAVAILABLE;
                }));
        options.copyCallValues(builder);
        return builder.build();
    }

    private <R> R run(
            Flow<R> flow, FrozenCall call, TransportSubmission.OriginalAttempt original, SendOptions options) {
        var refusal = localStop(original, flow);
        if (refusal.isPresent()) {
            return refusal.get();
        }
        var constraints = call.input.plan().model().routes().get(original.route());
        if (constraints == null) {
            return flow.stopped(HandoffStopReason.ADMISSION, new HandoffEvidence.Unproven(), localEvidence());
        }
        Optional<TransportExchange.ResponseSink> sink;
        try {
            sink = flow.open(constraints);
        } catch (RuntimeException unavailable) {
            return flow.stopped(HandoffStopReason.ADMISSION, new HandoffEvidence.Unproven(), localEvidence());
        }
        if (sink.isEmpty()) {
            return flow.stopped(HandoffStopReason.ADMISSION, new HandoffEvidence.Unproven(), localEvidence());
        }
        var limits = constraints.transport().reception();
        flow.trace = ExchangeTrace.withoutLedger(ExchangeTrace.Stage.CAPACITY, ExchangeTrace.End.PROVED_STOP);
        Optional<TransportSubmission.Ticket> ticket;
        try {
            ticket = switch (options.capacity) {
                case IMMEDIATE -> transport.tryReserve(original);
                case WAIT ->
                    transport instanceof ProtocolTransport.Waiting waiting
                            ? waiting.awaitReservation(original)
                            : Optional.empty();
            };
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return flow.stopped(HandoffStopReason.ADMISSION, new HandoffEvidence.Unproven(), localEvidence());
        } catch (RuntimeException unavailable) {
            return flow.stopped(HandoffStopReason.ADMISSION, new HandoffEvidence.Unproven(), localEvidence());
        }
        if (ticket.isEmpty()) {
            return localStop(original, flow)
                    .orElseGet(() ->
                            flow.stopped(HandoffStopReason.ADMISSION, new HandoffEvidence.Unproven(), localEvidence()));
        }
        var reserved = ticket.get();
        try {
            Scope scope;
            try {
                scope = flow.begin(limits);
            } catch (RuntimeException failure) {
                return flow.stopped(HandoffStopReason.ADMISSION, new HandoffEvidence.Unproven(), localEvidence());
            }
            try {
                return submit(flow, original, reserved, sink.get(), limits, options);
            } finally {
                cleanup(scope);
            }
        } finally {
            cleanup(reserved::close);
        }
    }

    private <R> R submit(
            Flow<R> flow,
            TransportSubmission.OriginalAttempt original,
            TransportSubmission.Ticket reserved,
            TransportExchange.ResponseSink sink,
            ReceptionLimits limits,
            SendOptions options) {
        TransportSubmission submission;
        try {
            var builder = TransportSubmission.builder(bounds)
                    .ticket(reserved)
                    .response(sink)
                    .format(flow.format())
                    .reception(limits);
            options.authorization.ifPresent(builder::connectionAuthorization);
            submission = builder.build();
        } catch (RuntimeException unavailable) {
            return flow.stopped(HandoffStopReason.ADMISSION, new HandoffEvidence.Unproven(), localEvidence());
        }
        flow.receivedBytes = OptionalLong.empty();
        flow.trace = ExchangeTrace.withoutLedger(ExchangeTrace.Stage.SUBMISSION, ExchangeTrace.End.TRANSPORT_FAILURE);
        try {
            var exchange = transport.submit(submission);
            try {
                flow.trace = ExchangeTrace.withoutLedger(
                        ExchangeTrace.Stage.COMPLETION, ExchangeTrace.End.TRANSPORT_FAILURE);
                var completion = exchange.completion().toCompletableFuture();
                try {
                    var received =
                            completion.get(original.window().remaining().total().toNanos(), TimeUnit.NANOSECONDS);
                    return settled(flow, result(flow, original, received));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    flow.trace =
                            ExchangeTrace.withoutLedger(ExchangeTrace.Stage.COMPLETION, ExchangeTrace.End.CANCELLATION);
                } catch (TimeoutException expired) {
                    flow.trace =
                            ExchangeTrace.withoutLedger(ExchangeTrace.Stage.COMPLETION, ExchangeTrace.End.DEADLINE);
                }
                return settled(flow, settleStopped(flow, original, exchange, completion));
            } finally {
                cleanup(exchange::close);
            }
        } catch (ExecutionException | RuntimeException unavailable) {
            LOGGER.warn("Unconfirmed exchange at {} with {}", flow.trace.stage(), flow.trace.end());
            cleanup(flow::abandon);
            return flow.uncertain(new HandoffEvidence.Unproven(), unknownEvidence(), NO_LATE_WRITE);
        }
    }

    private static <R> R settled(Flow<R> flow, R result) {
        cleanup(() -> flow.settled(result));
        return result;
    }

    private static void cleanup(Scope scope) {
        try {
            scope.close();
        } catch (RuntimeException unavailable) {
            LOGGER.warn("Exchange cleanup failed");
        }
    }

    private <R> R settleStopped(
            Flow<R> flow,
            TransportSubmission.OriginalAttempt original,
            TransportExchange exchange,
            CompletableFuture<TransportExchange.Result> completion) {
        cleanup(exchange::close);
        var settled = completion.getNow(null);
        if (settled != null) {
            return result(flow, original, settled);
        }
        var late = completion
                .thenCompose(received -> {
                    if (!received.belongsTo(original)) return NO_LATE_WRITE;
                    if (received.handoff() instanceof HandoffEvidence.Proven proof) {
                        return CompletableFuture.completedStage(Optional.of(
                                new FirstWriteFact(proof.exchange(), original.destination(), proof.observedAt())));
                    }
                    return received instanceof TransportExchange.Uncertain uncertain
                            ? uncertain.lateFirstWrite()
                            : NO_LATE_WRITE;
                })
                .thenApply(fact -> fact.filter(write -> original.exchange().equals(write.exchange())
                        && original.destination().equals(write.destination())));
        return flow.observed(new HandoffEvidence.Unproven(), unknownEvidence(), late);
    }

    private <R> Optional<R> localStop(TransportSubmission.OriginalAttempt original, Flow<R> flow) {
        var unproven = new HandoffEvidence.Unproven();
        if (closed) {
            return Optional.of(flow.stopped(HandoffStopReason.CLIENT_CLOSED, unproven, localEvidence()));
        }
        if (original.cancellation().cancelled()) {
            return Optional.of(flow.stopped(HandoffStopReason.CANCELLED, unproven, localEvidence()));
        }
        var remaining = original.window().remaining();
        if (!remaining.total().isPositive()
                || remaining.start().filter(time -> !time.isPositive()).isPresent()
                || original.notAfter()
                        .filter(time -> !clock.instant().isBefore(time))
                        .isPresent()) {
            return Optional.of(flow.notStarted(unproven, localEvidence()));
        }
        return Optional.empty();
    }

    private static <R> R result(
            Flow<R> flow, TransportSubmission.OriginalAttempt original, TransportExchange.Result result) {
        var exchange = original.exchange();
        if (!result.belongsTo(original)
                || result.handoff() instanceof HandoffEvidence.Proven proof && !exchange.equals(proof.exchange())) {
            flow.trace =
                    ExchangeTrace.withoutLedger(ExchangeTrace.Stage.COMPLETION, ExchangeTrace.End.MISMATCHED_RESULT);
            LOGGER.warn("Call outcome uncertain: the transport result belongs to another exchange");
            return flow.uncertain(new HandoffEvidence.Unproven(), unknownEvidence(), NO_LATE_WRITE);
        }
        flow.trace = ExchangeTrace.observed(result);
        flow.receivedBytes = flow.trace.wireBytes();
        if ((result instanceof TransportExchange.NotStarted || result instanceof TransportExchange.StoppedBeforeHandoff)
                && result.handoff() instanceof HandoffEvidence.Proven) {
            flow.trace = flow.trace.decoding(ExchangeTrace.End.MISMATCHED_RESULT);
            return flow.uncertain(result.handoff(), result.evidence(), NO_LATE_WRITE);
        }
        flow.ledger(result);
        return switch (result) {
            case TransportExchange.Received received -> {
                if (result.executeEntered()
                        && result.handoff() instanceof HandoffEvidence.Proven
                        && result.receiveStop().orElse(null) == TransportExchange.ReceiveStop.VERIFIED_EOF) {
                    try {
                        yield flow.received(original, received);
                    } catch (RuntimeException invalid) {
                        flow.trace = flow.trace.decoding(ExchangeTrace.End.DECODER_FAILURE);
                        yield flow.observed(result.handoff(), result.evidence(), NO_LATE_WRITE);
                    }
                }
                yield flow.observed(result.handoff(), result.evidence(), NO_LATE_WRITE);
            }
            case TransportExchange.Redirected redirected ->
                exchange.equals(redirected.redirect().exchange())
                        ? flow.redirected(redirected.redirect(), result.handoff(), result.evidence())
                        : flow.observed(result.handoff(), result.evidence(), NO_LATE_WRITE);
            case TransportExchange.NotStarted stopped ->
                switch (stopped.reason()) {
                    case START_WINDOW_CLOSED, TOTAL_WINDOW_CLOSED ->
                        flow.notStarted(result.handoff(), result.evidence());
                    case ATTEMPT_CLOSED, ATTEMPT_UNAVAILABLE ->
                        flow.stopped(HandoffStopReason.AUTHORITY, result.handoff(), result.evidence());
                };
            case TransportExchange.StoppedBeforeHandoff stopped ->
                flow.stopped(stopped.reason(), result.handoff(), result.evidence());
            case TransportExchange.Uncertain uncertain ->
                flow.observed(
                        result.handoff(),
                        result.evidence(),
                        uncertain
                                .lateFirstWrite()
                                .thenApply(fact -> fact.filter(write -> exchange.equals(write.exchange())
                                        && original.destination().equals(write.destination()))));
        };
    }

    @FunctionalInterface
    interface Scope {
        void close();
    }

    abstract static class Flow<R> {
        OptionalLong receivedBytes = OptionalLong.empty();
        ExchangeTrace trace =
                ExchangeTrace.withoutLedger(ExchangeTrace.Stage.LOCAL_OPENING, ExchangeTrace.End.PROVED_STOP);

        abstract R stopped(HandoffStopReason reason, HandoffEvidence handoff, TransportEvidence evidence);

        abstract R notStarted(HandoffEvidence handoff, TransportEvidence evidence);

        abstract R redirected(RedirectResponse redirect, HandoffEvidence handoff, TransportEvidence evidence);

        abstract R uncertain(
                HandoffEvidence handoff,
                TransportEvidence evidence,
                CompletionStage<Optional<FirstWriteFact>> lateFirstWrite);

        abstract R received(TransportSubmission.OriginalAttempt original, TransportExchange.Received received);

        abstract Optional<TransportExchange.ResponseSink> open(RouteConstraints constraints);

        abstract ReceiveBoundary.Format format();

        R observed(
                HandoffEvidence handoff,
                TransportEvidence evidence,
                CompletionStage<Optional<FirstWriteFact>> lateFirstWrite) {
            return uncertain(handoff, evidence, lateFirstWrite);
        }

        Scope begin(ReceptionLimits limits) {
            return () -> {};
        }

        void abandon() {}

        void ledger(TransportExchange.Result result) {}

        R settled(R result) {
            return result;
        }
    }

    static TransportEvidence localEvidence() {
        return TransportEvidence.builder().build();
    }

    static OriginalObservations.Sender observations(FrozenCall call) {
        return call.input.request().input() instanceof Generation generation
                        && !(generation.search() instanceof SearchRequest.Off)
                ? OBSERVATIONS.withHostedSearch()
                : OBSERVATIONS;
    }

    static CallOutcome.Uncertain unknown(FrozenCall call, ExchangeId original, TransportEvidence transport) {
        return observations(call).uncertain(original, transport);
    }

    static CallOutcome.Uncertain unknown(
            FrozenCall call, ExchangeId original, TransportEvidence transport, SingleCallDecoder decoder) {
        var sender = observations(call);
        if (decoder instanceof SingleCallDecoder.Streaming streaming) {
            OriginalObservations.Partial partial;
            try {
                partial = streaming.partial();
            } catch (RuntimeException unavailable) {
                return sender.uncertain(original, transport);
            }
            return sender.uncertain(original, transport, partial);
        }
        return sender.uncertain(original, transport);
    }

    private static TransportEvidence unknownEvidence() {
        return TransportEvidence.builder()
                .problems(Set.of(ObservationProblem.TRANSPORT_UNKNOWN))
                .build();
    }
}
