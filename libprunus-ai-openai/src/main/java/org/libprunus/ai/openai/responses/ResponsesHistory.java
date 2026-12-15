package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.member;
import static org.libprunus.ai.openai.responses.ResponsesJson.string;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.ItemKind;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.PartKind;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.Role;
import org.libprunus.ai.openai.responses.ResponsesWireKinds.Status;
import org.libprunus.ai.wire.JsonRecordReader.ProjectionFailure;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonLimits;
import org.libprunus.json.JsonNull;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonReadResult;
import org.libprunus.json.JsonReader;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;

final class ResponsesHistory {
    private ResponsesHistory() {}

    record Replay(List<JsonValue> earlier, List<JsonValue> latest) {
        @Override
        public String toString() {
            return "Responses history";
        }
    }

    private enum Stage {
        INPUT,
        RESPONSE,
        RESULTS
    }

    static Replay replay(List<Bytes> turns) {
        var earlier = new ArrayList<JsonValue>();
        var latest = new ArrayList<JsonValue>();
        var calls = new HashSet<String>();
        var identities = new HashSet<String>();
        for (int index = 0; index < turns.size(); index++) {
            var group = parse(turns.get(index));
            validate(group, calls, identities, Boundary.COMMITTED);
            (index == turns.size() - 1 ? latest : earlier).addAll(group.elements());
        }
        return new Replay(earlier, latest);
    }

    private enum Boundary {
        PENDING,
        COMMITTED
    }

    static List<JsonObject> pending(JsonArray group) {
        return validate(group, new HashSet<>(), new HashSet<>(), Boundary.PENDING);
    }

    private static List<JsonObject> validate(
            JsonArray group, Set<String> calls, Set<String> identities, Boundary boundary) {
        var pending = new ArrayList<JsonObject>();
        int answered = 0;
        var stage = Stage.INPUT;
        boolean message = false;
        for (var element : group.elements()) {
            if (!(element instanceof JsonObject item)) {
                throw invalid();
            }
            if (stage == Stage.INPUT && Role.of(string(item, "role")) == Role.USER) {
                if (item.members().size() != 2
                        || !(member(item, "content") instanceof JsonArray content)
                        || content.elements().size() != 1
                        || !(content.elements().getFirst() instanceof JsonObject part)
                        || part.members().size() != 2
                        || ResponsesWireKinds.InputPart.of(string(part, "type")) != ResponsesWireKinds.InputPart.TEXT
                        || string(part, "text") == null) {
                    throw invalid();
                }
                continue;
            }
            var kind = ItemKind.of(string(item, "type"));
            if (kind == ItemKind.FUNCTION_CALL_OUTPUT) {
                if (boundary != Boundary.COMMITTED
                        || answered >= pending.size()
                        || item.members().size() != 3
                        || string(item, "output") == null
                        || !requireNonBlankString(pending.get(answered), "call_id")
                                .equals(string(item, "call_id"))) {
                    throw invalid();
                }
                stage = Stage.RESULTS;
                answered++;
                continue;
            }
            if (stage == Stage.RESULTS || !identities.add(requireNonBlankString(item, "id"))) {
                throw invalid();
            }
            stage = Stage.RESPONSE;
            var status = Status.of(string(item, "status"));
            var reported = member(item, "status");
            if (reported != null
                    && !(kind == ItemKind.REASONING && reported == JsonNull.NULL)
                    && status != Status.COMPLETED) {
                throw invalid();
            }
            switch (kind) {
                case MESSAGE -> {
                    if (Role.of(string(item, "role")) != Role.ASSISTANT
                            || status != Status.COMPLETED
                            || !(member(item, "content") instanceof JsonArray content)
                            || content.elements().isEmpty()) {
                        throw invalid();
                    }
                    var phase = member(item, "phase");
                    if (phase != null
                            && phase != JsonNull.NULL
                            && ResponsesWireKinds.Phase.of(string(item, "phase")) == null) {
                        throw invalid();
                    }
                    for (var part : content.elements()) {
                        if (PartKind.of(string(part, "type")) != PartKind.OUTPUT_TEXT || string(part, "text") == null) {
                            throw invalid();
                        }
                    }
                    message = true;
                }
                case REASONING -> requireNonBlankString(item, "encrypted_content");
                case WEB_SEARCH_CALL -> {
                    if (status != Status.COMPLETED) {
                        throw invalid();
                    }
                }
                case FUNCTION_CALL -> {
                    int fields = member(item, "status") == null ? 5 : 6;
                    if (item.members().size() != fields) {
                        throw invalid();
                    }
                    if (!calls.add(requireNonBlankString(item, "call_id"))
                            || !(member(item, "arguments") instanceof JsonString)
                            || member(item, "namespace") != null) {
                        throw invalid();
                    }
                    requireNonBlankString(item, "name");
                    pending.add(item);
                }
                case FUNCTION_CALL_OUTPUT -> throw invalid();
                case null -> throw invalid();
            }
        }
        if (boundary == Boundary.COMMITTED
                && stage == Stage.INPUT
                && !group.elements().isEmpty()) return pending;
        if (!message && pending.isEmpty() || boundary == Boundary.COMMITTED && answered != pending.size()) {
            throw invalid();
        }
        return pending;
    }

    static String requireNonBlankString(JsonObject item, String field) {
        var value = string(item, field);
        if (value == null || value.isBlank()) {
            throw invalid();
        }
        return value;
    }

    static JsonArray parse(Bytes sequence) {
        var bytes = sequence.asReadOnlyBuffer();
        if (sequence.size() < 2 || bytes.get(0) != '[' || bytes.get(sequence.size() - 1) != ']') {
            throw invalid();
        }
        var reader = JsonReader.open(sequence, new JsonLimits(sequence.size(), new JsonLimits().maxContainerDepth()));
        JsonValue root;
        try {
            root = ResponsesRecord.data(reader.cursor());
        } catch (ProjectionFailure malformed) {
            throw invalid();
        }
        if (!(reader.finish() instanceof JsonReadResult.Accepted) || !(root instanceof JsonArray array)) {
            throw invalid();
        }
        return array;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid Responses history");
    }
}
