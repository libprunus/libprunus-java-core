package org.libprunus.ai.openai.responses;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import org.libprunus.ai.protocol.TurnRecovery;
import org.libprunus.ai.request.FunctionTool;
import org.libprunus.ai.request.ToolResult;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonObject;

interface ResponsesTurnRecovery extends TurnRecovery {
    @Override
    default Optional<Bytes> complete(Bytes prefix, List<Result> ordered, int maximumBytes) {
        if (prefix.size() > maximumBytes) {
            return Optional.empty();
        }
        return append(prefix, ResponsesHistory.pending(ResponsesHistory.parse(prefix)), ordered, maximumBytes);
    }

    static Optional<Bytes> append(Bytes prefix, List<JsonObject> calls, List<Result> ordered, int maximum) {
        if (calls.size() != ordered.size()) {
            return Optional.empty();
        }
        if (calls.isEmpty()) {
            return Optional.of(prefix);
        }
        var functions = new HashMap<String, FunctionTool>();
        var wireNames = new ArrayList<String>(calls.size());
        var tools = new ArrayList<ToolResult>(calls.size());
        for (int index = 0; index < calls.size(); index++) {
            var invocation = calls.get(index);
            var result = ordered.get(index);
            var name = ResponsesHistory.requireNonBlankString(invocation, "name");
            if (!ResponsesHistory.requireNonBlankString(invocation, "call_id")
                    .equals(result.result().call().text())) {
                return Optional.empty();
            }
            var function = result.accepted().orElse(null);
            if (function != null) {
                var previous = functions.putIfAbsent(name, function);
                if (previous != null && !function.reference().equals(previous.reference())) {
                    return Optional.empty();
                }
            } else if (!(result.result() instanceof ToolResult.ClosedError)) {
                return Optional.empty();
            }
            wireNames.add(name);
            tools.add(result.result());
        }
        return ResponsesToolResults.outputs(functions, wireNames, tools, maximum)
                .map(outputs -> ResponsesSequence.join(prefix, outputs, maximum));
    }
}
