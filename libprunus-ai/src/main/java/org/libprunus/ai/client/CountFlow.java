package org.libprunus.ai.client;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.RouteConstraints;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.outcome.HandoffEvidence;
import org.libprunus.ai.outcome.HandoffStopReason;
import org.libprunus.ai.outcome.InputTokenCountOutcome;
import org.libprunus.ai.outcome.RedirectResponse;
import org.libprunus.ai.outcome.TransportEvidence;
import org.libprunus.ai.protocol.InputTokenCounting;
import org.libprunus.ai.protocol.TransportExchange;
import org.libprunus.ai.protocol.TransportSubmission;
import org.libprunus.ai.routing.FirstWriteFact;
import org.libprunus.ai.wire.ReceiveBoundary;

final class CountFlow extends CallSender.Flow<InputTokenCountResult> {
    private final ExchangeId exchange;
    private final TransportSubmission.OriginalAttempt original;
    private final InputTokenCountPreparation.Prepared prepared;
    private InputTokenCounting.@Nullable Reader reader;

    CountFlow(
            ExchangeId exchange,
            TransportSubmission.OriginalAttempt original,
            InputTokenCountPreparation.Prepared prepared) {
        this.exchange = exchange;
        this.original = original;
        this.prepared = prepared;
    }

    static InputTokenCountResult local(FrozenCall call, ExchangeId identity, PreparationProblem problem) {
        InputTokenCountOutcome outcome = problem == PreparationProblem.CAPABILITY_UNSUPPORTED
                ? new InputTokenCountOutcome.Unsupported()
                : new InputTokenCountOutcome.StoppedBeforeHandoff(HandoffStopReason.ADMISSION);
        return InputTokenCountResult.builder()
                .exchange(identity)
                .destination(call.description().destination())
                .outcome(outcome)
                .handoff(new HandoffEvidence.Unproven())
                .evidence(CallSender.localEvidence())
                .lateFirstWrite(CallSender.NO_LATE_WRITE)
                .build();
    }

    @Override
    InputTokenCountResult stopped(HandoffStopReason reason, HandoffEvidence handoff, TransportEvidence evidence) {
        return result(
                new InputTokenCountOutcome.StoppedBeforeHandoff(reason), handoff, evidence, CallSender.NO_LATE_WRITE);
    }

    @Override
    InputTokenCountResult notStarted(HandoffEvidence handoff, TransportEvidence evidence) {
        return result(new InputTokenCountOutcome.NotStarted(), handoff, evidence, CallSender.NO_LATE_WRITE);
    }

    @Override
    InputTokenCountResult redirected(RedirectResponse redirect, HandoffEvidence handoff, TransportEvidence evidence) {
        return result(new InputTokenCountOutcome.Redirected(redirect), handoff, evidence, CallSender.NO_LATE_WRITE);
    }

    @Override
    InputTokenCountResult uncertain(
            HandoffEvidence handoff,
            TransportEvidence evidence,
            CompletionStage<Optional<FirstWriteFact>> lateFirstWrite) {
        return result(new InputTokenCountOutcome.Uncertain(), handoff, evidence, lateFirstWrite);
    }

    @Override
    InputTokenCountResult received(TransportSubmission.OriginalAttempt attempt, TransportExchange.Received received) {
        var decoded = Objects.requireNonNull(reader).finish(attempt, received);
        if (decoded.outcome() instanceof InputTokenCountOutcome.Uncertain) {
            trace = trace.decoding(ExchangeTrace.End.DECODER_FAILURE);
        }
        return result(
                decoded.outcome(),
                received.handoff(),
                received.evidence().with(decoded.providerCode(), decoded.problems()),
                CallSender.NO_LATE_WRITE);
    }

    @Override
    Optional<TransportExchange.ResponseSink> open(RouteConstraints constraints) {
        var opened = prepared.openCountReader(constraints.transport().reception());
        reader = opened;
        return Optional.of(opened);
    }

    @Override
    ReceiveBoundary.Format format() {
        return ReceiveBoundary.Format.JSON;
    }

    private InputTokenCountResult result(
            InputTokenCountOutcome outcome,
            HandoffEvidence handoff,
            TransportEvidence evidence,
            CompletionStage<Optional<FirstWriteFact>> lateFirstWrite) {
        return InputTokenCountResult.builder()
                .trace(trace)
                .exchange(exchange)
                .destination(original.destination())
                .path(original.request().path())
                .outcome(outcome)
                .handoff(handoff)
                .evidence(evidence)
                .lateFirstWrite(lateFirstWrite)
                .build();
    }
}
