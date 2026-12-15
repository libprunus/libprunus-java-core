package org.libprunus.ai.anthropic.messages;

import static org.libprunus.ai.anthropic.messages.MessagesJson.member;
import static org.libprunus.ai.anthropic.messages.MessagesJson.string;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.function.Consumer;
import org.libprunus.ai.wire.JsonRecordReader.ProjectionFailure;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;

final class MessagesBlock {
    private enum Kind {
        TEXT,
        THINKING,
        TOOL_USE,
        SERVER_TOOL_USE,
        OPAQUE
    }

    private final Kind kind;
    private final LinkedHashMap<String, JsonValue> fields = new LinkedHashMap<>();
    private final StringBuilder text = new StringBuilder();
    private final StringBuilder thinking = new StringBuilder();
    private final StringBuilder signature = new StringBuilder();
    private final StringBuilder input = new StringBuilder();
    private final ArrayList<JsonValue> citations = new ArrayList<>();

    MessagesBlock(JsonObject block) {
        kind = switch (string(block, "type")) {
            case "text" -> Kind.TEXT;
            case "thinking" -> Kind.THINKING;
            case "tool_use" -> Kind.TOOL_USE;
            case "server_tool_use" -> Kind.SERVER_TOOL_USE;
            default -> Kind.OPAQUE;
        };
        block.members().forEach(item -> fields.put(item.name(), item.value()));
        if (fields.get("text") instanceof JsonString initial) {
            text.append(initial.value());
        }
        if (fields.get("thinking") instanceof JsonString initial) {
            thinking.append(initial.value());
        }
        if (fields.get("citations") instanceof JsonArray initial) {
            citations.addAll(initial.elements());
        }
    }

    private void require(Kind expected) {
        if (kind != expected) {
            throw new ProjectionFailure();
        }
    }

    void append(JsonValue delta, Optional<Consumer<String>> preview) {
        switch (string(delta, "type")) {
            case "text_delta" -> {
                require(Kind.TEXT);
                String suffix = string(delta, "text");
                text.append(suffix);
                preview.ifPresent(observer -> observer.accept(suffix));
            }
            case "input_json_delta" -> {
                if (kind != Kind.TOOL_USE && kind != Kind.SERVER_TOOL_USE) {
                    throw new ProjectionFailure();
                }
                input.append(string(delta, "partial_json"));
            }
            case "thinking_delta" -> {
                require(Kind.THINKING);
                thinking.append(string(delta, "thinking"));
            }
            case "signature_delta" -> {
                require(Kind.THINKING);
                signature.append(string(delta, "signature"));
            }
            case "citations_delta" -> {
                require(Kind.TEXT);
                if (!(member(delta, "citation") instanceof JsonObject citation)) {
                    throw new ProjectionFailure();
                }
                citations.add(citation);
            }
            default -> throw new ProjectionFailure();
        }
    }

    JsonObject finish() {
        if (!text.isEmpty()) {
            fields.put("text", new JsonString(text.toString()));
        }
        if (!thinking.isEmpty()) {
            fields.put("thinking", new JsonString(thinking.toString()));
        }
        if (!signature.isEmpty()) {
            fields.put("signature", new JsonString(signature.toString()));
        }
        if (!input.isEmpty()) {
            var original = input.toString();
            var bytes = Bytes.copyOf(original.getBytes(StandardCharsets.UTF_8));
            if (kind == Kind.SERVER_TOOL_USE) {
                fields.put("input", MessagesJson.parse(bytes));
            } else {
                fields.put("input", arguments(bytes, original));
            }
        }
        if (!citations.isEmpty()) {
            fields.put("citations", new JsonArray(citations));
        }
        return new JsonObject(fields.entrySet().stream()
                .map(item -> new JsonMember(item.getKey(), item.getValue()))
                .toList());
    }

    private static JsonValue arguments(Bytes bytes, String original) {
        // A streamed argument may span several independently bounded event records.
        try {
            var value = MessagesJson.parse(bytes);
            return value instanceof JsonObject ? value : new JsonString(original);
        } catch (ProjectionFailure malformed) {
            return new JsonString(original);
        }
    }
}
