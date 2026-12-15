package org.libprunus.ai.wire;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.WIRE;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonBoolean;
import org.libprunus.json.JsonCursor;
import org.libprunus.json.JsonLimits;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonNull;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonReadResult;
import org.libprunus.json.JsonReader;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;

@NotApi
public final class JsonRecordReader {

    @NotApi
    public sealed interface Result<T> {
        @NotApi
        record Accepted<T>(T value) implements Result<T> {}

        @NotApi
        record Rejected<T>(Problem problem) implements Result<T> {}
    }

    @NotApi
    public enum Problem {
        RECEIVE_LIMIT(RefusalRule.LIMIT_EXCEEDED),
        RESPONSE_INVALID(RefusalRule.FORMAT),
        PROJECTION_INVALID(RefusalRule.CONSTRAINT);

        private final RefusalRule rule;

        Problem(RefusalRule rule) {
            this.rule = rule;
        }
    }

    @NotApi
    public static final class ProjectionFailure extends RuntimeException {
        public ProjectionFailure() {
            super("Invalid response projection");
        }
    }

    private final int recordBytes;
    private final JsonLimits limits;

    JsonRecordReader(ReceptionLimits reception) {
        BuilderLifecycle.require(reception, "receive limits", WIRE, PLURAL);
        recordBytes = reception.recordBytes();
        limits = new JsonLimits(recordBytes, reception.jsonDepth());
    }

    public static JsonRecordReader open(ReceptionLimits reception) {
        return new JsonRecordReader(reception);
    }

    /**
     * Stages fields in invocation-local state. Consumers commit an accepted projection after this method returns.
     * A projection may signal invalid provider facts with {@link ProjectionFailure}.
     */
    public <T> Result<T> read(Bytes record, Function<JsonCursor, T> stageFields) {
        BuilderLifecycle.require(record, "json record", WIRE);
        BuilderLifecycle.require(stageFields, "field projection", WIRE);
        if (record.size() > recordBytes) {
            return reject(Problem.RECEIVE_LIMIT);
        }
        JsonReader reader = JsonReader.open(record, limits);
        T staged;
        try {
            staged = stageFields.apply(reader.cursor());
        } catch (ProjectionFailure _) {
            Problem rejection = finish(reader);
            return reject(rejection == null ? Problem.PROJECTION_INVALID : rejection);
        }
        Problem rejection = finish(reader);
        return rejection == null ? new Result.Accepted<>(staged) : reject(rejection);
    }

    private static @Nullable Problem finish(JsonReader reader) {
        return switch (reader.finish()) {
            case JsonReadResult.Accepted _ -> null;
            case JsonReadResult.Rejected rejected ->
                switch (rejected.kind()) {
                    case TEXT_LENGTH, NESTING_DEPTH -> Problem.RECEIVE_LIMIT;
                    case JSON_SYNTAX, INVALID_UTF8, UNPAIRED_SURROGATE, NONCHARACTER, DUPLICATE_MEMBER ->
                        Problem.RESPONSE_INVALID;
                };
        };
    }

    private static <T> Result<T> reject(Problem problem) {
        WIRE.logRefusal(problem.rule, "json record");
        return new Result.Rejected<>(problem);
    }

    public static JsonValue tree(JsonCursor cursor) {
        var frames = new ArrayDeque<Frame>();
        while (cursor.next()) {
            JsonValue value;
            switch (cursor.token()) {
                case START_OBJECT -> {
                    frames.push(new ObjectFrame());
                    continue;
                }
                case START_ARRAY -> {
                    frames.push(new ArrayFrame());
                    continue;
                }
                case MEMBER_NAME -> {
                    var object = (ObjectFrame) frames.element();
                    object.name = cursor.text();
                    continue;
                }
                case END_OBJECT, END_ARRAY -> value = frames.pop().finish();
                case STRING -> value = new JsonString(cursor.text());
                case NUMBER -> value = new JsonNumber(cursor.text());
                case TRUE -> value = JsonBoolean.TRUE;
                case FALSE -> value = JsonBoolean.FALSE;
                case NULL -> value = JsonNull.NULL;
                default -> throw new ProjectionFailure();
            }
            if (frames.isEmpty()) {
                return value;
            }
            frames.element().add(value);
        }
        throw new ProjectionFailure();
    }

    private sealed interface Frame {
        void add(JsonValue value);

        JsonValue finish();
    }

    private static final class ObjectFrame implements Frame {
        private final List<JsonMember> fields = new ArrayList<>();
        private @Nullable String name;

        @Override
        public void add(JsonValue value) {
            if (fields.size() >= ConstructionBounds.PROFILE.items() || name == null) {
                throw new ProjectionFailure();
            }
            fields.add(new JsonMember(name, value));
            name = null;
        }

        @Override
        public JsonObject finish() {
            return new JsonObject(fields);
        }
    }

    private static final class ArrayFrame implements Frame {
        private final List<JsonValue> elements = new ArrayList<>();

        @Override
        public void add(JsonValue value) {
            if (elements.size() >= ConstructionBounds.PROFILE.items()) {
                throw new ProjectionFailure();
            }
            elements.add(value);
        }

        @Override
        public JsonArray finish() {
            return new JsonArray(elements);
        }
    }
}
