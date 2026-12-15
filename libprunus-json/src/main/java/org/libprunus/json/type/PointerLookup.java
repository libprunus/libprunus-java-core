package org.libprunus.json.type;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonValue;
import tools.jackson.core.JsonPointer;

final class PointerLookup {
    private PointerLookup() {}

    static void check(String text) {
        if (!text.isEmpty() && text.charAt(0) != '/')
            throw new IllegalArgumentException("Pointer must start with slash");
        for (int i = 0; i < text.length(); i++)
            if (text.charAt(i) == '~' && (++i == text.length() || "01".indexOf(text.charAt(i)) < 0))
                throw new IllegalArgumentException("Invalid pointer escape");
    }

    static String child(String text, String name) {
        return text + JsonPointer.empty().appendProperty(name);
    }

    static Optional<JsonValue> find(String text, JsonValue root) {
        JsonValue current = root;
        for (JsonPointer path = JsonPointer.compile(text); !path.matches(); path = path.tail()) {
            String name = path.getMatchingProperty();
            if (current instanceof JsonObject object) {
                var found = member(object, name);
                if (found.isEmpty()) return Optional.empty();
                current = found.get();
            } else if (current instanceof JsonArray array) {
                int at = path.getMatchingIndex();
                if (at < 0 || at >= array.elements().size()) return Optional.empty();
                current = array.elements().get(at);
            } else return Optional.empty();
        }
        return Optional.of(current);
    }

    static List<String> segments(String text) {
        var names = new ArrayList<String>();
        for (JsonPointer path = JsonPointer.compile(text); !path.matches(); path = path.tail())
            names.add(path.getMatchingProperty());
        return List.copyOf(names);
    }

    static Optional<JsonValue> member(JsonObject object, String name) {
        for (var entry : object.members()) if (entry.name().equals(name)) return Optional.of(entry.value());
        return Optional.empty();
    }
}
