package org.libprunus.ai.client;

import static org.libprunus.ai.client.PreparationProblem.HISTORY_UNAVAILABLE;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.identity.ModelIdentity;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.identity.ProcessingId;
import org.libprunus.ai.identity.ProviderCallId;
import org.libprunus.ai.outcome.CallOutcome;
import org.libprunus.ai.outcome.ExecutedAnswer;
import org.libprunus.ai.outcome.HandoffBasis;
import org.libprunus.ai.outcome.HandoffEvidence;
import org.libprunus.ai.outcome.OutputProblem;
import org.libprunus.ai.protocol.ProtocolPlan;
import org.libprunus.ai.protocol.SingleCallDecoder.End;
import org.libprunus.ai.protocol.SingleCallDecoder.Invocation;
import org.libprunus.ai.protocol.SingleCallDecoder.Reply;
import org.libprunus.ai.protocol.TurnRecovery;
import org.libprunus.ai.request.CommittedHistory;
import org.libprunus.ai.request.FunctionTool;
import org.libprunus.ai.request.Generation;
import org.libprunus.ai.request.ToolReference;
import org.libprunus.ai.request.ToolResult;
import org.libprunus.ai.snapshot.SnapshotCodec;
import org.libprunus.core.bytes.Bytes;

final class PendingTurns {
    private static final SnapshotCodec.EnvelopeFormat FORMAT = new SnapshotCodec.EnvelopeFormat(0x50545552, (short) 2);
    private static final byte TAG = 0;
    private static final String SUBJECT = "pending turn";

    private enum Selection {
        ACCEPTED,
        REJECTED
    }

    private final CommittedHistory.Issuer issuer;
    private final Map<ModelIdentity, ProtocolPlan> plans;
    private final ConstructionBounds bounds;
    private final int maximumBytes;

    PendingTurns(
            CommittedHistory.Issuer issuer,
            Map<ModelIdentity, ProtocolPlan> plans,
            ConstructionBounds bounds,
            int maximumBytes) {
        this.issuer = issuer;
        this.plans = plans;
        this.bounds = bounds;
        this.maximumBytes = maximumBytes;
    }

    Optional<Bytes> save(FrozenCall call, CallResult result) {
        try {
            var model = call.description().registration().identity();
            var reply = result.reply().orElseThrow();
            int maximum = bounds.historySnapshotBytes();
            if (result.original != call
                    || !(result.handoff() instanceof HandoffEvidence.Proven proof)
                    || !result.exchange().equals(proof.exchange())
                    || !(call.input.request().input() instanceof Generation generation)
                    || !(result.continuation.orElseThrow() instanceof TurnRecovery.Retained retained)
                    || !issuer.owns(generation.history(), model)
                    || generation.history().originalCount() >= bounds.items()
                    || reply.invocations().size() > bounds.items()
                    || !eligible(result.outcome(), reply)
                    || maximum <= SnapshotCodec.HEADER_BYTES) {
                return unavailable();
            }
            var output = new SnapshotCodec.Output(maximum - SnapshotCodec.HEADER_BYTES, SUBJECT);
            output.model(model);
            output.blob(call.description().semantics());
            output.text(call.description().adapter().name().text());
            output.text(call.description().adapter().version().text());
            output.text(call.decoding().route().delivery().name());
            output.text(call.decoding().route().processing().text());
            output.integer(call.maximumBytes);
            output.text(proof.exchange().text());
            output.text(proof.basis().name());
            output.text(proof.observedAt().toString());
            output.blob(CallPreparation.digest(call.request().body()));
            output.blob(issuer.save(generation.history(), bounds));
            output.integer(retained.leadingBytes());
            output.blob(retained.prefix());
            output.integer(reply.invocations().size());
            var distinct = new HashSet<ProviderCallId>();
            var offered = new HashSet<>(call.decoding().tools().values());
            for (var invocation : reply.invocations()) {
                if (!distinct.add(invocation.call())) {
                    return unavailable();
                }
                output.text(invocation.call().text());
                switch (invocation) {
                    case Invocation.Accepted accepted -> {
                        var reference = accepted.choice().tool();
                        if (!offered.contains(reference)) {
                            return unavailable();
                        }
                        output.text(Selection.ACCEPTED.name());
                        output.text(reference.name());
                        output.blob(reference.contentHash());
                    }
                    case Invocation.Rejected ignored -> output.text(Selection.REJECTED.name());
                }
            }
            return Optional.of(SnapshotCodec.envelope(FORMAT, TAG, output.seal(), maximum));
        } catch (RuntimeException failure) {
            return unavailable();
        }
    }

    private static boolean eligible(CallOutcome outcome, Reply reply) {
        return switch (outcome) {
            case CallOutcome.Answered answer
            when answer.answer() instanceof ExecutedAnswer.Candidate ->
                reply.end() == End.DONE && reply.invocations().isEmpty();
            case CallOutcome.Answered answer
            when answer.answer() instanceof ExecutedAnswer.Invalid invalid ->
                invalid.problem() == OutputProblem.TOOL_SELECTION_INVALID
                        && reply.end() == End.TOOL_CALLS
                        && reply.invocations().stream().anyMatch(Invocation.Rejected.class::isInstance);
            case CallOutcome.ToolCalls calls -> {
                var choices = calls.choices();
                if (reply.end() != End.TOOL_CALLS
                        || choices.isEmpty()
                        || choices.size() != reply.invocations().size()) {
                    yield false;
                }
                for (int index = 0; index < choices.size(); index++) {
                    if (!(reply.invocations().get(index) instanceof Invocation.Accepted accepted)
                            || !choices.get(index).equals(accepted.choice())) {
                        yield false;
                    }
                }
                yield true;
            }
            default -> false;
        };
    }

    HistoryCommit commit(
            Bytes snapshot, HistoryRecoveryAuthority authority, List<ToolResult> tools, List<FunctionTool> functions) {
        var stage = HistoryRefusal.SNAPSHOT;
        try {
            if (snapshot.size() > bounds.historySnapshotBytes()
                    || tools.size() > bounds.items()
                    || functions.size() > bounds.items()
                    || !authority.verified(snapshot)) {
                return refused(stage);
            }
            var envelope = SnapshotCodec.open(snapshot, FORMAT).orElseThrow();
            if (envelope.version() != FORMAT.version() || envelope.tag() != TAG) {
                return refused(stage);
            }
            var input = new SnapshotCodec.Input(envelope.payload(), bounds, SUBJECT);
            stage = HistoryRefusal.ROUTE;
            var model = input.model();
            var plan = plans.get(model);
            if (plan == null
                    || !issuer.semantics(model).equals(input.blob())
                    || !plan.adapter().name().text().equals(input.text())
                    || !plan.adapter().version().text().equals(input.text())) {
                return refused(stage);
            }
            var route = new OperationRoute(
                    Operation.GENERATE, Delivery.valueOf(input.text()), new ProcessingId(input.text(), bounds));
            int maximum = input.count();
            if (route.delivery() == Delivery.BATCH
                    || !plan.model().routes().containsKey(route)
                    || !(plan.projection(route) instanceof TurnRecovery recovery)
                    || maximum == 0
                    || maximum > maximumBytes
                    || maximum > plan.model().routes().get(route).transport().encodedRequestBytes()) {
                return refused(stage);
            }
            stage = HistoryRefusal.SNAPSHOT;
            new ExchangeId(input.text(), bounds);
            HandoffBasis.valueOf(input.text());
            Instant.parse(input.text());
            DEFAULT.requireSha256(input.blob(), "frozen request digest");
            stage = HistoryRefusal.PRIOR;
            // The authority authenticated the enclosing bytes, including this exact prior snapshot.
            var saved = input.blob();
            var prior = issuer.restore(saved, bounds, saved::equals).orElseThrow();
            if (!issuer.owns(prior, model) || prior.originalCount() >= bounds.items()) {
                return refused(stage);
            }
            stage = HistoryRefusal.SNAPSHOT;
            int leading = input.count();
            var prefix = input.blob();
            stage = HistoryRefusal.RESULTS;
            var ordered = results(input, List.copyOf(tools), functions);
            stage = HistoryRefusal.SNAPSHOT;
            if (input.remaining() != 0 || leading >= prefix.size() || prefix.size() == 0 || prefix.size() > maximum) {
                return refused(stage);
            }
            stage = HistoryRefusal.RESULTS;
            var completed = recovery.complete(prefix, ordered, maximum);
            if (completed.isEmpty()) {
                return refused(stage);
            }
            stage = HistoryRefusal.SEQUENCE;
            var sequence = completed.get();
            if (sequence.size() == 0 || sequence.size() > maximum) {
                return refused(stage);
            }
            return new HistoryCommit.Committed(issuer.append(
                    prior, model, new CommittedHistory.Issuer.Sequence(sequence, ordered.size(), leading)));
        } catch (RuntimeException unavailable) {
            return refused(stage);
        }
    }

    private List<TurnRecovery.Result> results(
            SnapshotCodec.Input input, List<ToolResult> tools, List<FunctionTool> functions) {
        if (input.count() != tools.size()) {
            throw SnapshotCodec.malformed(SUBJECT);
        }
        var installed = new HashMap<ToolReference, FunctionTool>();
        for (var function : functions) {
            if (installed.putIfAbsent(function.reference(), function) != null) {
                throw SnapshotCodec.malformed(SUBJECT);
            }
        }
        var distinct = new HashSet<ProviderCallId>();
        var ordered = new ArrayList<TurnRecovery.Result>(tools.size());
        for (var result : tools) {
            if (!result.call().equals(new ProviderCallId(input.text(), bounds)) || !distinct.add(result.call())) {
                throw SnapshotCodec.malformed(SUBJECT);
            }
            switch (Selection.valueOf(input.text())) {
                case REJECTED -> {
                    if (!(result instanceof ToolResult.ClosedError)) {
                        throw SnapshotCodec.malformed(SUBJECT);
                    }
                    ordered.add(new TurnRecovery.Result(result, Optional.empty()));
                }
                case ACCEPTED -> {
                    var reference = new ToolReference(input.text(), input.blob(), bounds);
                    var function = installed.get(reference);
                    if (function == null) {
                        throw SnapshotCodec.malformed(SUBJECT);
                    }
                    ordered.add(new TurnRecovery.Result(result, Optional.of(function)));
                }
            }
        }
        return List.copyOf(ordered);
    }

    private static Optional<Bytes> unavailable() {
        CallPreparation.recordRefusal(HISTORY_UNAVAILABLE);
        return Optional.empty();
    }

    private static HistoryCommit refused(HistoryRefusal reason) {
        CallPreparation.recordRefusal(HISTORY_UNAVAILABLE);
        return new HistoryCommit.Refused(HISTORY_UNAVAILABLE, reason);
    }
}
