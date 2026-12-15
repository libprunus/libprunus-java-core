package org.libprunus.ai.anthropic.messages;

import static org.libprunus.ai.anthropic.messages.MessagesJson.field;
import static org.libprunus.ai.anthropic.messages.MessagesJson.member;
import static org.libprunus.ai.anthropic.messages.MessagesJson.object;
import static org.libprunus.ai.anthropic.messages.MessagesJson.string;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.libprunus.ai.protocol.SingleCallDecoder;
import org.libprunus.ai.protocol.SingleCallDecoder.Invocation;
import org.libprunus.ai.protocol.TurnRecovery;
import org.libprunus.ai.request.ToolResult;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonBoolean;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonValue;

final class MessagesHistory implements TurnRecovery.Retained {
    private final MessagesRequest.Prepared prepared;
    private final List<JsonValue> content;
    private final List<Invocation> invocations;

    MessagesHistory(MessagesRequest.Prepared prepared, SingleCallDecoder.Reply reply) {
        this.prepared = prepared;
        content = reply.parts();
        invocations = reply.invocations();
    }

    @Override
    public Bytes prefix() {
        var turn = new ArrayList<>(submitted());
        turn.add(object(field("role", "assistant"), new JsonMember("content", new JsonArray(content))));
        return MessagesJson.encode(new JsonArray(turn), prepared.maximumBytes());
    }

    @Override
    public int leadingBytes() {
        var input = submitted();
        return input.isEmpty()
                ? 0
                : MessagesJson.encode(new JsonArray(input), prepared.maximumBytes())
                        .size();
    }

    private List<JsonValue> submitted() {
        var submitted = MessagesJson.parse(prepared.request().body());
        if (!(member(submitted, "messages") instanceof JsonArray messages))
            throw new IllegalArgumentException("Invalid submitted messages");
        int earlier = 0;
        for (var previous : prepared.input().history()) {
            earlier = Math.addExact(
                    earlier,
                    ((JsonArray) MessagesJson.parse(previous)).elements().size());
        }
        return messages.elements().subList(earlier, messages.elements().size());
    }

    @Override
    public Optional<Bytes> sequence(List<ToolResult> results) {
        if (results.size() != invocations.size()) {
            return Optional.empty();
        }
        for (int index = 0; index < invocations.size(); index++) {
            if (!invocations.get(index).matches(results.get(index))) return Optional.empty();
        }
        return complete(prefix(), results, prepared.maximumBytes());
    }

    private static List<String> calls(JsonValue assistant) {
        if (!string(assistant, "role").equals("assistant")
                || !(member(assistant, "content") instanceof JsonArray blocks))
            throw new IllegalArgumentException("Invalid assistant message");
        var calls = new ArrayList<String>();
        for (var block : blocks.elements()) {
            switch (string(block, "type")) {
                case "tool_use" -> calls.add(string(block, "id"));
                default -> {}
            }
        }
        return calls;
    }

    static Optional<Bytes> complete(Bytes prefix, List<ToolResult> results, int maximum) {
        if (!(MessagesJson.parse(prefix) instanceof JsonArray pending)
                || pending.elements().isEmpty()) return Optional.empty();
        var calls = calls(pending.elements().getLast());
        if (calls.size() != results.size()) return Optional.empty();
        if (results.isEmpty()) return Optional.of(prefix);
        var replies = new ArrayList<JsonValue>();
        for (int index = 0; index < results.size(); index++) {
            var result = results.get(index);
            if (!calls.get(index).equals(result.call().text())) return Optional.empty();
            var fields = new ArrayList<JsonMember>();
            fields.add(field("type", "tool_result"));
            fields.add(field("tool_use_id", result.call().text()));
            switch (result) {
                case ToolResult.Output output -> {
                    var projected = output.projected(candidate -> {
                        var block = new ArrayList<>(fields);
                        block.add(field(
                                "content", MessagesJson.text(MessagesJson.encode(candidate, Bytes.MAXIMUM_SIZE))));
                        return reply(List.of(new JsonObject(block)));
                    });
                    fields.add(field("content", MessagesJson.text(MessagesJson.encode(projected, maximum))));
                }
                case ToolResult.ClosedError failure -> {
                    fields.add(field("content", failure.error().message()));
                    fields.add(new JsonMember("is_error", JsonBoolean.TRUE));
                }
            }
            replies.add(new JsonObject(fields));
        }
        var turn = new ArrayList<>(pending.elements());
        turn.add(reply(replies));
        return Optional.of(MessagesJson.encode(new JsonArray(turn), maximum));
    }

    private static JsonObject reply(List<JsonValue> replies) {
        return object(field("role", "user"), new JsonMember("content", new JsonArray(replies)));
    }

    static List<JsonValue> replay(Bytes sequence) {
        if (!(MessagesJson.parse(sequence) instanceof JsonArray turn)
                || turn.elements().isEmpty()) throw new IllegalArgumentException("Invalid Messages history");
        var items = turn.elements();
        int index = switch (string(items.getFirst(), "role")) {
            case "user" -> 1;
            case "assistant" -> 0;
            default -> throw new IllegalArgumentException("Invalid Messages role");
        };
        if (index == items.size()) return items;
        var calls = calls(items.get(index++));
        if (calls.isEmpty() && index == items.size()) return items;
        if (calls.isEmpty()
                || index + 1 != items.size()
                || !string(items.get(index), "role").equals("user")
                || !(member(items.get(index), "content") instanceof JsonArray results)
                || results.elements().size() != calls.size())
            throw new IllegalArgumentException("Unpaired Messages results");
        for (int ordinal = 0; ordinal < calls.size(); ordinal++) {
            var result = results.elements().get(ordinal);
            if (!string(result, "type").equals("tool_result")
                    || !string(result, "tool_use_id").equals(calls.get(ordinal)))
                throw new IllegalArgumentException("Invalid Messages result");
        }
        return items;
    }
}
