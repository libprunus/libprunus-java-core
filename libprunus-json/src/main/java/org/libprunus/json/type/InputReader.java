package org.libprunus.json.type;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonBoolean;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonNull;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonReadResult;
import org.libprunus.json.JsonReader;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonToken;
import org.libprunus.json.JsonTreeGate;
import org.libprunus.json.JsonTreeResult;
import org.libprunus.json.JsonValue;
import org.libprunus.json.LineColumn;
import org.libprunus.json.type.TypePlan.Budget;
import org.libprunus.json.type.TypePlan.Input;
import org.libprunus.json.type.TypePlan.InputReading;
import org.libprunus.json.type.TypePlan.Issue;
import org.libprunus.json.type.TypePlan.Measurements;
import org.libprunus.json.type.TypePlan.Pointer;
import org.libprunus.json.type.TypePlan.Problems;
import org.libprunus.json.type.TypePlan.ReadOptions;
import org.libprunus.json.type.TypePlan.Rejected;
import org.libprunus.json.type.TypePlan.Rule;
import org.libprunus.json.type.TypePlan.Site;

final class InputReader {
    enum Mode {
        STRICT,
        DRAFT
    }

    private static final class Frame {
        private final Pointer pointer;
        private final List<JsonMember> members = new ArrayList<>();
        private final List<JsonValue> elements = new ArrayList<>();
        private @Nullable String key;

        Frame(Pointer pointer) {
            this.pointer = pointer;
        }

        Pointer next() {
            return key == null ? pointer.index(elements.size()) : pointer.child(key);
        }

        void add(JsonValue value) {
            if (key == null) elements.add(value);
            else {
                members.add(new JsonMember(key, value));
                key = null;
            }
        }
    }

    private InputReader() {}

    static InputReading read(Bytes bytes, ReadOptions options, Mode mode) {
        Budget limits = options.budget();
        if (bytes.size() > limits.bytes()) return new Rejected(Problems.one(Rule.BYTES, options.prefix()));
        JsonReader reader = switch (mode) {
            case DRAFT -> JsonReader.draft(bytes, limits.json());
            case STRICT -> JsonReader.open(bytes, limits.json());
        };
        var positions = new HashMap<Pointer, LineColumn>();
        var stack = new ArrayDeque<Frame>();
        int members = 0, items = 0, depth = 0;
        JsonValue root = JsonNull.NULL;
        var cursor = reader.cursor();
        while (cursor.next()) {
            var token = cursor.token();
            if (token == JsonToken.MEMBER_NAME) {
                if (++members > limits.members()) return over(reader, Rule.MEMBERS, stack.element().pointer);
                stack.element().key = cursor.text();
                continue;
            }
            JsonValue value;
            if (token == JsonToken.END_ARRAY || token == JsonToken.END_OBJECT) {
                var frame = stack.pop();
                value = token == JsonToken.END_ARRAY ? new JsonArray(frame.elements) : new JsonObject(frame.members);
            } else {
                if (++items > limits.items())
                    return over(reader, Rule.ITEMS, stack.isEmpty() ? options.prefix() : stack.element().pointer);
                var pointer =
                        stack.isEmpty() ? options.prefix() : stack.element().next();
                positions.put(pointer, cursor.position());
                if (token == JsonToken.START_ARRAY || token == JsonToken.START_OBJECT) {
                    stack.push(new Frame(pointer));
                    depth = Math.max(depth, stack.size());
                    continue;
                }
                value = switch (token) {
                    case STRING -> new JsonString(cursor.text());
                    case NUMBER -> new JsonNumber(cursor.text());
                    case TRUE -> JsonBoolean.TRUE;
                    case FALSE -> JsonBoolean.FALSE;
                    case NULL -> JsonNull.NULL;
                    case MEMBER_NAME, START_ARRAY, START_OBJECT, END_ARRAY, END_OBJECT ->
                        throw new IllegalStateException();
                };
            }
            if (stack.isEmpty()) root = value;
            else stack.element().add(value);
        }
        if (reader.finish() instanceof JsonReadResult.Rejected failure) {
            Rule rule = switch (failure.kind()) {
                case JSON_SYNTAX -> Rule.JSON_SYNTAX;
                case INVALID_UTF8 -> Rule.INVALID_UTF8;
                case UNPAIRED_SURROGATE -> Rule.UNPAIRED_SURROGATE;
                case NONCHARACTER -> Rule.NONCHARACTER;
                case DUPLICATE_MEMBER -> Rule.DUPLICATE;
                case TEXT_LENGTH -> Rule.WRITTEN;
                case NESTING_DEPTH -> Rule.DEPTH;
            };
            var site = new Site(Optional.empty(), Optional.of(failure.position()), List.of());
            return new Rejected(Problems.of(List.of(new Issue(rule, site, Optional.empty(), Map.of()))));
        }
        long written = 0;
        var buffer = bytes.asReadOnlyBuffer();
        while (buffer.hasRemaining()) if ((buffer.get() & 192) != 128) written++;
        return new Input(root, new Measurements(bytes.size(), written, depth, members, items), positions, options);
    }

    private static Rejected over(JsonReader reader, Rule rule, Pointer pointer) {
        var site = new Site(Optional.of(pointer), Optional.of(reader.cursor().position()), List.of());
        reader.stop();
        return new Rejected(Problems.of(List.of(new Issue(rule, site, Optional.empty(), Map.of()))));
    }

    static InputReading read(JsonValue tree, ReadOptions options) {
        var limits = options.budget();
        var gate = JsonTreeGate.exact(tree, limits.json(), options.proofs());
        if (gate instanceof JsonTreeResult.Rejected failure) {
            var rule = switch (failure.kind()) {
                case DUPLICATE_MEMBER -> Rule.DUPLICATE;
                case UNPAIRED_SURROGATE -> Rule.UNPAIRED_SURROGATE;
                case NONCHARACTER -> Rule.NONCHARACTER;
                case TEXT_LENGTH -> Rule.WRITTEN;
                case NESTING_DEPTH -> Rule.DEPTH;
                case NUMBER_OUT_OF_RANGE -> Rule.RANGE;
            };
            Pointer pointer = options.prefix();
            JsonValue node = tree;
            for (int slot : failure.position().slots()) {
                if (node instanceof JsonObject object) {
                    var member = object.members().get(slot);
                    pointer = pointer.child(member.name());
                    node = member.value();
                } else if (node instanceof JsonArray array) {
                    pointer = pointer.index(slot);
                    node = array.elements().get(slot);
                }
            }
            if (rule == Rule.DUPLICATE)
                return new Rejected(Problems.of(List.of(new Issue(
                        rule, new Site(Optional.empty(), Optional.empty(), List.of()), Optional.empty(), Map.of()))));
            return new Rejected(Problems.one(rule, pointer));
        }
        var facts = ((JsonTreeResult.Accepted) gate).proof().measures();
        if (facts.bytes() > limits.bytes()) return new Rejected(Problems.one(Rule.BYTES, options.prefix()));
        if (facts.members() > limits.members()) return new Rejected(Problems.one(Rule.MEMBERS, options.prefix()));
        if (facts.items() > limits.items()) return new Rejected(Problems.one(Rule.ITEMS, options.prefix()));
        return new Input(
                tree,
                new Measurements(
                        facts.bytes(), facts.written(), facts.depth(), (int) facts.members(), (int) facts.items()),
                Map.of(),
                options);
    }
}
