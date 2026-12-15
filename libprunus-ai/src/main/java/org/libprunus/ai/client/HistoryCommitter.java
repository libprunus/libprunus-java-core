package org.libprunus.ai.client;

import java.util.HashSet;
import java.util.function.IntFunction;
import org.libprunus.ai.identity.ProviderCallId;
import org.libprunus.ai.outcome.CallOutcome;
import org.libprunus.ai.outcome.ExecutedAnswer;
import org.libprunus.ai.outcome.HandoffEvidence;
import org.libprunus.ai.outcome.OutputProblem;
import org.libprunus.ai.protocol.SingleCallDecoder.End;
import org.libprunus.ai.protocol.SingleCallDecoder.Invocation;
import org.libprunus.ai.request.CommittedHistory;
import org.libprunus.ai.request.Generation;

final class HistoryCommitter {
    private HistoryCommitter() {}

    static HistoryCommit commit(
            HistoryCommitRequest request, CommittedHistory.Issuer issuer, int maximumTurns, int maximumBytes) {
        var call = request.call;
        var result = request.result;
        if (result.original != call
                || !(result.handoff() instanceof HandoffEvidence.Proven proof)
                || !result.exchange().equals(proof.exchange())
                || !(call.input.request().input() instanceof Generation generation)
                || !generation.history().equals(request.prior)
                || result.continuation.isEmpty()) {
            return new HistoryCommit.Refused(PreparationProblem.HISTORY_UNAVAILABLE, HistoryRefusal.REQUEST);
        }
        switch (result.outcome()) {
            case CallOutcome.Answered answer
            when answer.answer() instanceof ExecutedAnswer.Candidate -> {
                if (!request.tools.isEmpty()) {
                    return new HistoryCommit.Refused(PreparationProblem.CALL_INVALID, HistoryRefusal.RESULTS);
                }
            }
            case CallOutcome.Answered answer
            when answer.answer() instanceof ExecutedAnswer.Invalid invalid
                    && invalid.problem() == OutputProblem.TOOL_SELECTION_INVALID -> {
                var reply = result.reply().orElse(null);
                if (reply == null
                        || reply.end() != End.TOOL_CALLS
                        || reply.invocations().stream().noneMatch(Invocation.Rejected.class::isInstance)) {
                    return new HistoryCommit.Refused(PreparationProblem.HISTORY_UNAVAILABLE, HistoryRefusal.REQUEST);
                }
                if (!matches(request, reply.invocations().size(), reply.invocations()::get)) {
                    return new HistoryCommit.Refused(PreparationProblem.CALL_INVALID, HistoryRefusal.RESULTS);
                }
            }
            case CallOutcome.ToolCalls calls -> {
                if (!matches(
                        request,
                        calls.choices().size(),
                        index -> new Invocation.Accepted(calls.choices().get(index)))) {
                    return new HistoryCommit.Refused(PreparationProblem.CALL_INVALID, HistoryRefusal.RESULTS);
                }
            }
            default -> {
                return new HistoryCommit.Refused(PreparationProblem.HISTORY_UNAVAILABLE, HistoryRefusal.REQUEST);
            }
        }
        var model = call.description().registration().identity();
        if (!issuer.owns(request.prior, model) || request.prior.originalCount() >= maximumTurns) {
            return new HistoryCommit.Refused(PreparationProblem.HISTORY_UNAVAILABLE, HistoryRefusal.PRIOR);
        }
        try {
            var continuation = result.continuation.orElseThrow();
            var next = continuation.sequence(request.tools);
            if (next == null) return unavailable();
            if (next.isEmpty())
                return new HistoryCommit.Refused(PreparationProblem.CALL_INVALID, HistoryRefusal.RESULTS);
            var sequence = next.orElseThrow();
            if (sequence.size() == 0 || sequence.size() > maximumBytes) return unavailable();
            int leading = continuation.leadingBytes();
            int count = request.tools.size();
            return new HistoryCommit.Committed(
                    leading == 0
                            ? issuer.append(request.prior, model, sequence, count)
                            : issuer.append(
                                    request.prior,
                                    model,
                                    new CommittedHistory.Issuer.Sequence(sequence, count, leading)));
        } catch (RuntimeException unavailable) {
            return unavailable();
        }
    }

    private static HistoryCommit.Refused unavailable() {
        return new HistoryCommit.Refused(PreparationProblem.HISTORY_UNAVAILABLE, HistoryRefusal.SEQUENCE);
    }

    private static boolean matches(HistoryCommitRequest request, int count, IntFunction<Invocation> original) {
        if (count != request.tools.size()) {
            return false;
        }
        var distinct = new HashSet<ProviderCallId>();
        var frozenTools = new HashSet<>(request.call.decoding().tools().values());
        for (int index = 0; index < count; index++) {
            var invocation = original.apply(index);
            if (!invocation.matches(request.tools.get(index))
                    || !distinct.add(invocation.call())
                    || invocation instanceof Invocation.Accepted accepted
                            && !frozenTools.contains(accepted.choice().tool())) {
                return false;
            }
        }
        return true;
    }
}
