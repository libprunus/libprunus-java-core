package org.libprunus.ai.openai.responses;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.outcome.ReceivedHeader;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonBoolean;
import org.libprunus.json.JsonLimits;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonOutput;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonTreeGate;
import org.libprunus.json.JsonTreeResult;
import org.libprunus.json.JsonValue;
import org.libprunus.json.JsonWriteResult;
import org.libprunus.json.JsonWriter;

final class ResponsesJson {
    private ResponsesJson() {}

    static JsonMember field(String name, String value) {
        return new JsonMember(name, new JsonString(value));
    }

    static JsonObject object(JsonMember... fields) {
        return new JsonObject(List.of(fields));
    }

    static JsonBoolean bool(boolean value) {
        return value ? JsonBoolean.TRUE : JsonBoolean.FALSE;
    }

    /** True when exactly one content type is present and it is the expected media type, optionally with a UTF-8 charset. */
    static boolean hasContentType(List<ReceivedHeader> headers, String expected) {
        boolean found = false;
        for (var header : headers) {
            if ("content-type".equalsIgnoreCase(header.name())) {
                String[] parts = header.value().split(";", -1);
                if (found
                        || !expected.equalsIgnoreCase(parts[0].strip())
                        || parts.length > 2
                        || parts.length == 2 && !"charset=utf-8".equalsIgnoreCase(parts[1].strip())) {
                    return false;
                }
                found = true;
            }
        }
        return found;
    }

    static void requireTree(JsonValue value, int budget) {
        if (!(JsonTreeGate.check(value, new JsonLimits(budget, new JsonLimits().maxContainerDepth()), List.of())
                instanceof JsonTreeResult.Accepted)) {
            throw new IllegalArgumentException("Invalid Responses JSON");
        }
    }

    static Bytes encode(JsonValue value, int budget) {
        requireTree(value, budget);
        if (JsonWriter.canonical(value, budget, JsonOutput.bytes(budget)) instanceof JsonWriteResult.Written written) {
            return written.utf8();
        }
        throw new IllegalArgumentException("Responses JSON exceeds the encoding budget");
    }

    static String text(Bytes bytes) {
        return UTF_8.decode(bytes.asReadOnlyBuffer()).toString();
    }

    static @Nullable JsonValue member(@Nullable JsonValue value, String name) {
        if (value instanceof JsonObject object) {
            for (var member : object.members()) {
                if (member.name().equals(name)) {
                    return member.value();
                }
            }
        }
        return null;
    }

    static @Nullable String string(@Nullable JsonValue value, String name) {
        return member(value, name) instanceof JsonString text ? text.value() : null;
    }
}
