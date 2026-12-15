package org.libprunus.ai.anthropic.messages;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.wire.JsonRecordReader;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonLimits;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonOutput;
import org.libprunus.json.JsonReadResult;
import org.libprunus.json.JsonReader;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;
import org.libprunus.json.JsonWriteResult;
import org.libprunus.json.JsonWriter;

final class MessagesJson {
    private MessagesJson() {}

    static JsonMember field(String name, String value) {
        return new JsonMember(name, new JsonString(value));
    }

    static JsonObject object(JsonMember... fields) {
        return new JsonObject(List.of(fields));
    }

    static @Nullable JsonValue member(@Nullable JsonValue container, String key) {
        if (container instanceof JsonObject object) {
            for (var member : object.members()) {
                if (member.name().equals(key)) {
                    return member.value();
                }
            }
        }
        return null;
    }

    static String string(JsonValue object, String key) {
        if (member(object, key) instanceof JsonString value) {
            return value.value();
        }
        throw new JsonRecordReader.ProjectionFailure();
    }

    static Bytes encode(JsonValue value, int limit) {
        if (JsonWriter.canonical(value, limit, JsonOutput.bytes(limit)) instanceof JsonWriteResult.Written written) {
            return written.utf8();
        }
        throw new IllegalArgumentException("Messages encoding exceeds its limit");
    }

    static String text(Bytes bytes) {
        return StandardCharsets.UTF_8.decode(bytes.asReadOnlyBuffer()).toString();
    }

    static JsonValue parse(Bytes bytes) {
        var reader = JsonReader.open(bytes, new JsonLimits(bytes.size(), new JsonLimits().maxContainerDepth()));
        var tree = JsonRecordReader.tree(reader.cursor());
        if (!(reader.finish() instanceof JsonReadResult.Accepted)) {
            throw new JsonRecordReader.ProjectionFailure();
        }
        return tree;
    }
}
