package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.member;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.libprunus.ai.outcome.Answer;
import org.libprunus.ai.outcome.ExecutedAnswer;
import org.libprunus.ai.outcome.OutputProblem;
import org.libprunus.ai.protocol.BlockEncoding;
import org.libprunus.ai.protocol.SingleCallDecoder.Invocation;
import org.libprunus.ai.protocol.SingleCallDecoder.VerifiedTurn;
import org.libprunus.ai.protocol.TurnRecovery;
import org.libprunus.ai.request.FunctionTool;
import org.libprunus.ai.request.ToolResult;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonValue;

final class ResponsesTurn implements TurnRecovery.Retained {
    private record Prefix(Bytes bytes, int leadingBytes) {}

    private final Prefix prefix;
    private final List<JsonObject> calls;
    private final List<Optional<FunctionTool>> functions;
    private final int maximum;

    private ResponsesTurn(Prefix prefix, List<JsonObject> calls, List<Optional<FunctionTool>> functions, int maximum) {
        this.prefix = prefix;
        this.calls = calls;
        this.functions = functions;
        this.maximum = maximum;
    }

    static Optional<VerifiedTurn> retain(
            ResponsesRequest.Prepared prepared,
            ResponsesCompletion completion,
            JsonArray output,
            Bytes originalOutput) {
        try {
            var calls = ResponsesHistory.pending(output);
            var invocations = completion.invocations();
            if (calls.size() != invocations.size() || !eligible(completion)) {
                return Optional.empty();
            }
            var functions = new ArrayList<Optional<FunctionTool>>(calls.size());
            for (int index = 0; index < calls.size(); index++) {
                var call = calls.get(index);
                var invocation = invocations.get(index);
                var name = ResponsesHistory.requireNonBlankString(call, "name");
                if (!invocation.call().text().equals(ResponsesHistory.requireNonBlankString(call, "call_id"))) {
                    return Optional.empty();
                }
                switch (invocation) {
                    case Invocation.Accepted accepted -> {
                        var function = prepared.functions().get(name);
                        if (function == null
                                || !function.reference()
                                        .equals(accepted.choice().tool())) {
                            return Optional.empty();
                        }
                        functions.add(Optional.of(function));
                    }
                    case Invocation.Rejected rejected -> {
                        if (!rejected.wireName().equals(name)
                                || !rejected.arguments().equals(member(call, "arguments"))) {
                            return Optional.empty();
                        }
                        functions.add(Optional.empty());
                    }
                }
            }
            int maximum = prepared.route().maximumBytes();
            if (originalOutput.size() > maximum) {
                return Optional.empty();
            }
            var prefix = prependInputs(prepared, originalOutput);
            return Optional.of(new ResponsesTurn(prefix, calls, functions, maximum));
        } catch (RuntimeException unavailable) {
            return Optional.empty();
        }
    }

    private static boolean eligible(ResponsesCompletion completion) {
        var invocations = completion.invocations();
        return switch (completion.output()) {
            case ResponsesCompletion.Answered answered ->
                answered.answer() instanceof ExecutedAnswer.Candidate candidate
                                && candidate.value() instanceof Answer.Text
                                && invocations.isEmpty()
                        || answered.answer() instanceof ExecutedAnswer.Invalid invalid
                                && invalid.problem() == OutputProblem.TOOL_SELECTION_INVALID
                                && invocations.stream().anyMatch(Invocation.Rejected.class::isInstance);
            case ResponsesCompletion.Selected selected -> {
                if (invocations.isEmpty()
                        || invocations.size() != selected.choices().size()) {
                    yield false;
                }
                for (int index = 0; index < invocations.size(); index++) {
                    if (!(invocations.get(index) instanceof Invocation.Accepted accepted)
                            || !accepted.choice().equals(selected.choices().get(index))) {
                        yield false;
                    }
                }
                yield true;
            }
        };
    }

    private static Prefix prependInputs(ResponsesRequest.Prepared prepared, Bytes output) {
        var inputs = prepared.generation().turn();
        if (inputs.isEmpty()) {
            return new Prefix(output, 0);
        }
        var route = prepared.route();
        var projection = route.plan().projection(route.operation());
        var items = new ArrayList<JsonValue>(inputs.size());
        int remaining = route.maximumBytes() - output.size();
        for (var binding : inputs) {
            if (remaining <= 0
                    || !(projection.projectBinding(binding, remaining) instanceof BlockEncoding.Written item)) {
                throw new IllegalArgumentException("Responses turn unavailable");
            }
            items.add(ResponsesRequest.message("user", ResponsesJson.text(item.bytes())));
            remaining -= item.bytes().size();
        }
        var encoded = ResponsesJson.encode(new JsonArray(items), route.maximumBytes() - output.size());
        if (!ResponsesSequence.containsTurn(prepared.request().body(), encoded)) {
            throw new IllegalArgumentException("Responses input differs from the original turn");
        }
        return new Prefix(ResponsesSequence.join(encoded, output, route.maximumBytes()), encoded.size());
    }

    @Override
    public Bytes prefix() {
        return prefix.bytes();
    }

    @Override
    public int leadingBytes() {
        return prefix.leadingBytes();
    }

    @Override
    public Optional<Bytes> sequence(List<ToolResult> orderedResults) {
        if (orderedResults.size() != calls.size()) {
            return Optional.empty();
        }
        var ordered = new ArrayList<TurnRecovery.Result>(calls.size());
        for (int index = 0; index < calls.size(); index++) {
            ordered.add(new TurnRecovery.Result(orderedResults.get(index), functions.get(index)));
        }
        return ResponsesTurnRecovery.append(prefix.bytes(), calls, ordered, maximum);
    }
}
