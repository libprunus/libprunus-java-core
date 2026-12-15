package org.libprunus.ai.client;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.catalog.RouteConstraints;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.outcome.CallOutcome;
import org.libprunus.ai.outcome.ExecutedAnswer;
import org.libprunus.ai.outcome.HandoffEvidence;
import org.libprunus.ai.outcome.HandoffStopReason;
import org.libprunus.ai.outcome.OutputProblem;
import org.libprunus.ai.outcome.RedirectResponse;
import org.libprunus.ai.outcome.TransportEvidence;
import org.libprunus.ai.protocol.SingleCallDecoder;
import org.libprunus.ai.protocol.TransportExchange;
import org.libprunus.ai.protocol.TransportSubmission;
import org.libprunus.ai.request.Generation;
import org.libprunus.ai.routing.FirstWriteFact;
import org.libprunus.ai.usage.Dimension;
import org.libprunus.ai.usage.Quantity;
import org.libprunus.ai.wire.ReceiveBoundary;

final class SingleFlow extends CallSender.Flow<CallResult> {
    private final FrozenCall call;
    private final ExchangeId exchange;
    private final SendOptions options;
    private final TransportSubmission.@Nullable OriginalAttempt original;
    private final ObservationDelivery observers;
    private @Nullable SingleCallDecoder decoder;
    private @Nullable ResponseCapturing capturing;
    private TransportExchange.@Nullable Result ledger;
    private ObservationDelivery.@Nullable Session session;

    SingleFlow(
            FrozenCall call,
            ExchangeId exchange,
            SendOptions options,
            TransportSubmission.@Nullable OriginalAttempt original,
            ObservationDelivery observers) {
        this.call = call;
        this.exchange = exchange;
        this.options = options;
        this.original = original;
        this.observers = observers;
    }

    @Override
    CallResult stopped(HandoffStopReason reason, HandoffEvidence handoff, TransportEvidence evidence) {
        return outcome(
                new CallOutcome.StoppedBeforeHandoff(reason),
                handoff,
                Optional.empty(),
                Optional.empty(),
                CallSender.NO_LATE_WRITE);
    }

    @Override
    CallResult notStarted(HandoffEvidence handoff, TransportEvidence evidence) {
        return outcome(
                new CallOutcome.NotStarted(), handoff, Optional.empty(), Optional.empty(), CallSender.NO_LATE_WRITE);
    }

    @Override
    CallResult redirected(RedirectResponse redirect, HandoffEvidence handoff, TransportEvidence evidence) {
        return outcome(
                new CallOutcome.Redirected(redirect),
                handoff,
                Optional.empty(),
                Optional.of(capture()),
                CallSender.NO_LATE_WRITE);
    }

    @Override
    CallResult uncertain(
            HandoffEvidence handoff,
            TransportEvidence evidence,
            CompletionStage<Optional<FirstWriteFact>> lateFirstWrite) {
        return outcome(
                CallSender.unknown(call, exchange, evidence),
                handoff,
                Optional.empty(),
                Optional.of(capture()),
                lateFirstWrite);
    }

    @Override
    CallResult observed(
            HandoffEvidence handoff,
            TransportEvidence evidence,
            CompletionStage<Optional<FirstWriteFact>> lateFirstWrite) {
        return outcome(
                CallSender.unknown(call, exchange, evidence, Objects.requireNonNull(decoder)),
                handoff,
                Optional.empty(),
                Optional.of(capture()),
                lateFirstWrite);
    }

    @Override
    CallResult received(TransportSubmission.OriginalAttempt attempt, TransportExchange.Received received) {
        var observations = CallSender.observations(call)
                .received(exchange, received.exchange(), received.handoff(), received.evidence());
        var decoded = Objects.requireNonNull(decoder)
                .finish(new SingleCallDecoder.FinishInput(
                        attempt, received, call.encoding, options.citationDestination, observations));
        if (exchange.equals(decoded.exchange()) && observations.owns(decoded.outcome())) {
            var evidence = switch (decoded.outcome()) {
                case CallOutcome.Answered answer -> Optional.of(answer.evidence());
                case CallOutcome.ToolCalls tools -> Optional.of(tools.evidence());
                default -> Optional.<org.libprunus.ai.outcome.Observation>empty();
            };
            if (call.input.request().input() instanceof Generation generation
                    && evidence.isPresent()
                    && evidence.get().usage().quantity(Dimension.OUTPUT) instanceof Quantity.Reported output
                    && output.source() == org.libprunus.ai.usage.QuantitySource.PROVIDER_FIELD
                    && output.value() > generation.maximumOutputTokens()) {
                var invalid = new CallOutcome.Answered(
                        new ExecutedAnswer.Invalid(OutputProblem.OUTPUT_LIMIT), evidence.get());
                decoded = new SingleCallDecoder.Decoded(
                        exchange,
                        invalid,
                        Optional.empty(),
                        decoded.reply().map(reply -> new SingleCallDecoder.Reply(reply.end(), List.of(), List.of())));
            }
            if (decoded.outcome() instanceof CallOutcome.Uncertain) {
                trace = trace.decoding(ExchangeTrace.End.DECODER_FAILURE);
            }
            return new CallResult(
                    call,
                    exchange,
                    decoded.outcome(),
                    received.handoff(),
                    decoded.continuation(),
                    decoded.reply(),
                    receivedBytes,
                    Optional.of(capture()),
                    CallSender.NO_LATE_WRITE,
                    trace);
        }
        trace = trace.decoding(ExchangeTrace.End.MISMATCHED_RESULT);
        return observed(received.handoff(), received.evidence(), CallSender.NO_LATE_WRITE);
    }

    @Override
    Optional<TransportExchange.ResponseSink> open(RouteConstraints constraints) {
        var plan = call.input.plan();
        var route = Objects.requireNonNull(original).route();
        if (plan.openDecoder(exchange, route) instanceof SingleCallDecoder opened) {
            decoder = opened;
            var recording = new ResponseCapturing(
                    opened,
                    Math.min(
                            options.captureBytes,
                            constraints.transport().reception().decodedBytes()));
            capturing = recording;
            return Optional.of(recording);
        }
        return Optional.empty();
    }

    @Override
    ReceiveBoundary.Format format() {
        return Objects.requireNonNull(original).route().delivery() == Delivery.STREAM
                ? ReceiveBoundary.Format.SSE
                : ReceiveBoundary.Format.JSON;
    }

    @Override
    CallSender.Scope begin(ReceptionLimits limits) {
        if (Objects.requireNonNull(original).route().delivery() == Delivery.STREAM
                && decoder instanceof SingleCallDecoder.Streaming streaming
                && (options.preview.isPresent() || options.search.isPresent())) {
            var opened = observers.open(options.preview, options.search, limits);
            session = opened;
            streaming.observe(
                    opened.text(), opened::stopPreview, opened.search().map(delivery -> delivery::receive));
            return opened::close;
        }
        return () -> {};
    }

    @Override
    void abandon() {
        if (session != null) {
            session.endSearch();
        }
    }

    @Override
    void ledger(TransportExchange.Result result) {
        ledger = result;
    }

    @Override
    CallResult settled(CallResult result) {
        if (session != null) {
            if (result.outcome() instanceof CallOutcome.Answered || result.outcome() instanceof CallOutcome.ToolCalls) {
                session.end();
            } else {
                session.endSearch();
            }
        }
        return result;
    }

    private CallResult.ResponseCapture capture() {
        return Objects.requireNonNull(capturing).capture(Optional.ofNullable(ledger));
    }

    private CallResult outcome(
            CallOutcome outcome,
            HandoffEvidence handoff,
            Optional<SingleCallDecoder.VerifiedTurn> continuation,
            Optional<CallResult.ResponseCapture> capture,
            CompletionStage<Optional<FirstWriteFact>> lateFirstWrite) {
        return new CallResult(
                call,
                exchange,
                outcome,
                handoff,
                continuation,
                Optional.empty(),
                receivedBytes,
                capture,
                lateFirstWrite,
                trace);
    }
}
