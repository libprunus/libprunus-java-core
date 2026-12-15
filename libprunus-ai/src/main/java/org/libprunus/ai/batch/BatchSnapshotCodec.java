package org.libprunus.ai.batch;

import static org.libprunus.ai.batch.BatchSnapshotTags.TAG_BYTES;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import org.libprunus.ai.batch.BatchSnapshotTags.PresenceTag;
import org.libprunus.ai.batch.BatchSnapshotTags.Tagged;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.snapshot.SnapshotCodec;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonBoolean;
import org.libprunus.json.JsonCursor;
import org.libprunus.json.JsonLimits;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonNull;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonOutput;
import org.libprunus.json.JsonReadResult;
import org.libprunus.json.JsonReader;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonToken;
import org.libprunus.json.JsonValue;
import org.libprunus.json.JsonWriteResult;
import org.libprunus.json.JsonWriter;

final class BatchSnapshotCodec {

    private BatchSnapshotCodec() {}

    static final String ENVELOPE = "batch snapshot envelope";

    static IllegalArgumentException malformed() {
        return SnapshotCodec.malformed(ENVELOPE);
    }

    private static int codePointBudget(int bytes) {
        return Math.min(bytes, JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS);
    }

    static final class Output extends SnapshotCodec.Output {
        private int remainingNodes;

        private final int schemaDepth;

        Output(int maximum, ConstructionBounds bounds) {
            super(maximum, ENVELOPE);
            schemaDepth = bounds.batchSchemaDepth();
            remainingNodes = bounds.items();
        }

        void tag(Tagged value) {
            ensure(TAG_BYTES);
            builder.append(scratch.clear().put((byte) value.tag()).flip());
        }

        void number(long value) {
            ensure(Long.BYTES);
            builder.append(scratch.clear().putLong(value).flip());
        }

        void time(Instant value) {
            number(value.getEpochSecond());
            integer(value.getNano());
        }

        void optionalTime(Optional<Instant> value) {
            tag(PresenceTag.of(value.isPresent()));
            value.ifPresent(this::time);
        }

        void schema(JsonValue value) {
            var levels = new ArrayDeque<Iterator<?>>();
            levels.push(List.of(value).iterator());
            while (!levels.isEmpty()) {
                var children = levels.element();
                if (!children.hasNext()) {
                    levels.pop();
                } else {
                    if (remainingNodes == 0) {
                        throw SnapshotCodec.exceeded(ENVELOPE);
                    }
                    remainingNodes--;
                    var child = children.next();
                    JsonValue node = child instanceof JsonMember member ? member.value() : (JsonValue) child;
                    if ((node instanceof JsonArray || node instanceof JsonObject) && levels.size() > schemaDepth) {
                        throw SnapshotCodec.exceeded(ENVELOPE);
                    }
                    switch (node) {
                        case JsonArray array -> levels.push(array.elements().iterator());
                        case JsonObject object -> levels.push(object.members().iterator());
                        case JsonString ignored -> {}
                        case JsonNumber ignored -> {}
                        case JsonBoolean ignored -> {}
                        case JsonNull ignored -> {}
                    }
                }
            }
            int remaining = maximum - builder.size() - Integer.BYTES;
            if (remaining <= 0
                    || !(JsonWriter.canonical(value, codePointBudget(remaining), JsonOutput.bytes(remaining))
                            instanceof JsonWriteResult.Written written)) {
                throw SnapshotCodec.exceeded(ENVELOPE);
            }
            blob(written.utf8());
        }
    }

    static final class Input extends SnapshotCodec.Input {
        private int remainingNodes;

        Input(ByteBuffer bytes, ConstructionBounds bounds) {
            super(bytes, bounds, ENVELOPE);
            remainingNodes = bounds.items();
        }

        ConstructionBounds bounds() {
            return bounds;
        }

        int tag() {
            return Byte.toUnsignedInt(bytes.get());
        }

        boolean present() {
            return switch (PresenceTag.fromTag(tag())) {
                case ABSENT -> false;
                case PRESENT -> true;
            };
        }

        long positiveOrZeroLong() {
            long value = bytes.getLong();
            if (value < 0) {
                throw malformed();
            }
            return value;
        }

        Bytes digest() {
            return copy(ConstructionBounds.SHA256_BYTES);
        }

        @Override
        public String text() {
            String value = externalText();
            if (value.startsWith("\ufeff")) {
                throw malformed();
            }
            return value;
        }

        String externalText() {
            return super.text();
        }

        Instant time() {
            long second = bytes.getLong();
            int nanos = count();
            if (nanos >= 1_000_000_000) {
                throw malformed();
            }
            return Instant.ofEpochSecond(second, nanos);
        }

        Optional<Instant> optionalTime() {
            return present() ? Optional.of(time()) : Optional.empty();
        }

        JsonValue schema() {
            Bytes encoded = blob();
            if (encoded.size() == 0) {
                throw malformed();
            }
            var reader = JsonReader.open(encoded, new JsonLimits(Math.min(bounds.batchSchemaDepth(), remainingNodes)));
            var cursor = reader.cursor();
            if (!cursor.next()) {
                throw malformed();
            }
            var value = json(cursor);
            if (!(reader.finish() instanceof JsonReadResult.Accepted)
                    || !(JsonWriter.canonical(value, codePointBudget(encoded.size()), JsonOutput.bytes(encoded.size()))
                            instanceof JsonWriteResult.Written written)
                    || !written.utf8().equals(encoded)) {
                throw malformed();
            }
            return value;
        }

        private JsonValue json(JsonCursor cursor) {
            var parents = new ArrayDeque<Container>();
            do {
                JsonValue value;
                var token = cursor.token();
                switch (token) {
                    case END_ARRAY, END_OBJECT -> value = parents.pop().finish();
                    case MEMBER_NAME -> {
                        ((ObjectMembers) parents.element()).name = cursor.text();
                        continue;
                    }
                    default -> {
                        if (remainingNodes == 0) {
                            throw malformed();
                        }
                        remainingNodes--;
                        if (token == JsonToken.START_OBJECT || token == JsonToken.START_ARRAY) {
                            parents.push(token == JsonToken.START_OBJECT ? new ObjectMembers() : new ArrayElements());
                            continue;
                        }
                        value = switch (token) {
                            case STRING -> new JsonString(cursor.text());
                            case NUMBER -> new JsonNumber(cursor.text());
                            case TRUE -> JsonBoolean.TRUE;
                            case FALSE -> JsonBoolean.FALSE;
                            case NULL -> JsonNull.NULL;
                            case START_ARRAY, END_ARRAY, START_OBJECT, END_OBJECT, MEMBER_NAME -> throw malformed();
                        };
                    }
                }
                if (parents.isEmpty()) {
                    return value;
                }
                parents.element().add(value);
            } while (cursor.next());
            throw malformed();
        }
    }

    private sealed interface Container {
        void add(JsonValue value);

        JsonValue finish();
    }

    private static final class ArrayElements implements Container {
        private final ArrayList<JsonValue> elements = new ArrayList<>();

        @Override
        public void add(JsonValue value) {
            elements.add(value);
        }

        @Override
        public JsonArray finish() {
            return new JsonArray(elements);
        }
    }

    private static final class ObjectMembers implements Container {
        private final ArrayList<JsonMember> members = new ArrayList<>();
        private String name = "";

        @Override
        public void add(JsonValue value) {
            members.add(new JsonMember(name, value));
        }

        @Override
        public JsonObject finish() {
            return new JsonObject(members);
        }
    }
}
