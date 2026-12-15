package org.libprunus.ai.cache.encoding;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.List;
import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonOutput;
import org.libprunus.json.JsonValue;
import org.libprunus.json.JsonWriteResult;
import org.libprunus.json.JsonWriter;

public final class CanonicalSemantics {

    private CanonicalSemantics() {}

    public static Bytes encode(
            JsonValue value, int maximumBytes, String subject, BoundRefusal treeLimit, BoundRefusal outputLimit) {
        if (!treeFits(value, maximumBytes)) {
            throw treeLimit.exceeded(subject);
        }
        JsonOutput output = JsonOutput.bytes(maximumBytes);
        if (JsonWriter.canonical(value, maximumBytes, output) instanceof JsonWriteResult.Written written) {
            return written.utf8();
        }
        throw outputLimit.exceeded(subject);
    }

    public static boolean treeFits(JsonValue value, int maximumBytes) {
        var pending = new ArrayDeque<Iterator<?>>();
        pending.push(List.of(value).iterator());
        int remaining = maximumBytes;
        while (!pending.isEmpty()) {
            Iterator<?> children = pending.element();
            if (!children.hasNext()) {
                pending.pop();
                continue;
            }
            Object child = children.next();
            if (child instanceof JsonMember member) {
                child = member.value();
            }
            if (--remaining < 0) {
                return false;
            }
            List<?> nested = switch (child) {
                case JsonObject object -> object.members();
                case JsonArray array -> array.elements();
                default -> List.of();
            };
            if (nested.size() > remaining) {
                return false;
            }
            if (!nested.isEmpty()) {
                pending.push(nested.iterator());
            }
        }
        return true;
    }
}
