package org.libprunus.json;

import java.util.ArrayDeque;
import org.jspecify.annotations.Nullable;
import org.libprunus.json.JsonRefusal.Operation;
import org.libprunus.json.JsonRefusal.Rule;

final class TreeTraversal {

    private TreeTraversal() {}

    static void emit(JsonValue root, JsonEmitter emitter) {
        ArrayDeque<Frame> containers = new ArrayDeque<>();
        if (!value(root, emitter, containers)) {
            return;
        }
        while (!containers.isEmpty()) {
            Frame frame = containers.element();
            if (frame.nextIndex == frame.size) {
                if (!emitter.emit(frame.endToken, null)) {
                    return;
                }
                containers.pop();
                continue;
            }

            int index = frame.nextIndex++;
            JsonValue child;
            switch (frame) {
                case ObjectFrame object -> {
                    JsonMember member = object.member(index);
                    if (!emitter.emit(JsonToken.MEMBER_NAME, member.name())) {
                        return;
                    }
                    child = member.value();
                }
                case ArrayFrame array -> child = array.array.elements().get(index);
            }
            if (!value(child, emitter, containers)) {
                return;
            }
        }
    }

    private static boolean value(JsonValue value, JsonEmitter emitter, ArrayDeque<Frame> containers) {
        return switch (value) {
            case JsonObject object -> {
                if (!emitter.emit(JsonToken.START_OBJECT, null)) {
                    yield false;
                }
                int size = object.members().size();
                if (size != 0 && !emitter.checkFirstMemberQuoteBudget()) {
                    yield false;
                }
                containers.push(new ObjectFrame(object, size));
                yield true;
            }
            case JsonArray array -> {
                if (!emitter.emit(JsonToken.START_ARRAY, null)) {
                    yield false;
                }
                containers.push(new ArrayFrame(array));
                yield true;
            }
            case JsonString string -> emitter.emit(JsonToken.STRING, string.value());
            case JsonNumber number -> emitter.emit(JsonToken.NUMBER, number.literal());
            case JsonBoolean bool ->
                switch (bool) {
                    case TRUE -> emitter.emit(JsonToken.TRUE, null);
                    case FALSE -> emitter.emit(JsonToken.FALSE, null);
                };
            case JsonNull ignored -> emitter.emit(JsonToken.NULL, null);
        };
    }

    private abstract static sealed class Frame permits ObjectFrame, ArrayFrame {

        private final int size;
        private final JsonToken endToken;
        private int nextIndex;

        private Frame(int size, JsonToken endToken) {
            this.size = size;
            this.endToken = endToken;
        }
    }

    private static final class ObjectFrame extends Frame {

        private final JsonObject object;
        private final JsonMember @Nullable [] order;

        private ObjectFrame(JsonObject object, int size) {
            super(size, JsonToken.END_OBJECT);
            this.object = object;
            order = size > 1 ? ObjectKeyOrder.sort(object) : null;
        }

        private JsonMember member(int index) {
            if (order == null) {
                return object.members().get(index);
            }
            JsonMember member = order[index];
            if (index > 0 && member.name().equals(order[index - 1].name())) {
                JsonRefusal.log(Rule.DUPLICATE_MEMBER, Operation.WRITE);
                throw new IllegalArgumentException("duplicate JSON member name");
            }
            return member;
        }
    }

    private static final class ArrayFrame extends Frame {

        private final JsonArray array;

        private ArrayFrame(JsonArray array) {
            super(array.elements().size(), JsonToken.END_ARRAY);
            this.array = array;
        }
    }
}
