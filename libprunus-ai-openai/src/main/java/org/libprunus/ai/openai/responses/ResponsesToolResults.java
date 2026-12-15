package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.encode;
import static org.libprunus.ai.openai.responses.ResponsesJson.field;
import static org.libprunus.ai.openai.responses.ResponsesJson.object;
import static org.libprunus.ai.openai.responses.ResponsesJson.requireTree;
import static org.libprunus.ai.openai.responses.ResponsesJson.text;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.SchemaFeature;
import org.libprunus.ai.request.FunctionTool;
import org.libprunus.ai.request.ToolResult;
import org.libprunus.ai.schema.Strictness;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonValue;

final class ResponsesToolResults {
    private static final Set<SchemaFeature> RESULT_FEATURES = Set.copyOf(EnumSet.allOf(SchemaFeature.class));

    private ResponsesToolResults() {}

    static Optional<Bytes> outputs(
            Map<String, FunctionTool> functions, List<String> wireNames, List<ToolResult> committed, int maximum) {
        if (committed.isEmpty() || committed.size() != wireNames.size() || maximum <= 0) return Optional.empty();
        var outputs = new ArrayList<JsonValue>(committed.size());
        int remaining = maximum;
        for (int index = 0; index < committed.size(); index++) {
            var result = committed.get(index);
            var value = valid(functions.get(wireNames.get(index)), result, maximum, remaining);
            if (value == null) return Optional.empty();
            remaining -= appendOutput(outputs, result, value, remaining);
        }
        return Optional.of(encode(new JsonArray(outputs), maximum));
    }

    private static int appendOutput(List<JsonValue> items, ToolResult result, JsonValue value, int remaining) {
        var projected = result instanceof ToolResult.Output output
                ? output.projected(candidate -> envelope(result, encode(candidate, Bytes.MAXIMUM_SIZE)))
                : value;
        var payload = encode(projected, remaining);
        items.add(envelope(result, payload));
        return payload.size();
    }

    private static JsonObject envelope(ToolResult result, Bytes payload) {
        return object(
                field("type", "function_call_output"),
                field("call_id", result.call().text()),
                field("output", text(payload)));
    }

    private static @Nullable JsonValue valid(
            @Nullable FunctionTool tool, ToolResult result, int maximum, int remaining) {
        return switch (result) {
            case ToolResult.Output output -> {
                if (tool == null || !(tool.outputSchema() instanceof JsonObject schema)) {
                    yield null;
                }
                requireTree(schema, maximum);
                requireTree(output.value(), remaining);
                if (tool.outputRoot().isPresent()) {
                    yield ResponsesArguments.valid(tool.outputRoot().orElseThrow(), output.value())
                            ? output.value()
                            : null;
                }
                ResponsesSchema.checkSchema(schema, Strictness.RELAXED, RESULT_FEATURES);
                yield ResponsesSchema.accepts(schema, output.value()) ? output.value() : null;
            }
            case ToolResult.ClosedError closed -> {
                var value = object(field("error", closed.error().message()));
                requireTree(value, remaining);
                yield value;
            }
        };
    }
}
