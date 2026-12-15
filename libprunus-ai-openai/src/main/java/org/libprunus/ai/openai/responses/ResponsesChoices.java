package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.member;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;

sealed interface ResponsesChoices {
    Set<String> CONSTANT_MEMBERS = Set.of("const", "type", "description", "title");

    @Nullable
    JsonObject select(JsonValue actual);

    record Constants(Map<String, JsonObject> alternatives) implements ResponsesChoices {
        @Override
        public @Nullable JsonObject select(JsonValue actual) {
            return actual instanceof JsonString label ? alternatives.get(label.value()) : null;
        }
    }

    record Tagged(String tag, Map<String, JsonObject> branches) implements ResponsesChoices {
        @Override
        public @Nullable JsonObject select(JsonValue actual) {
            return member(actual, tag) instanceof JsonString label ? branches.get(label.value()) : null;
        }
    }

    static @Nullable ResponsesChoices of(@Nullable JsonValue alternatives) {
        if (!(alternatives instanceof JsonArray array) || array.elements().isEmpty()) return null;
        var objects = new ArrayList<JsonObject>(array.elements().size());
        for (var item : array.elements()) {
            if (!(item instanceof JsonObject object)) return null;
            objects.add(object);
        }
        var constants = constants(objects);
        return constants != null ? constants : tagged(objects);
    }

    private static boolean textual(@Nullable JsonValue type) {
        return type == null || type instanceof JsonString text && text.value().equals("string");
    }

    private static @Nullable Constants constants(List<JsonObject> objects) {
        var alternatives = new LinkedHashMap<String, JsonObject>();
        for (var object : objects) {
            if (!(member(object, "const") instanceof JsonString label)
                    || object.members().stream().anyMatch(field -> !CONSTANT_MEMBERS.contains(field.name()))
                    || !textual(member(object, "type"))
                    || alternatives.putIfAbsent(label.value(), object) != null) {
                return null;
            }
        }
        return new Constants(alternatives);
    }

    private static @Nullable Tagged tagged(List<JsonObject> objects) {
        if (!(member(objects.get(0), "properties") instanceof JsonObject first)) return null;
        for (var candidate : first.members()) {
            var branches = branches(candidate.name(), objects);
            if (branches != null) return new Tagged(candidate.name(), branches);
        }
        return null;
    }

    private static @Nullable Map<String, JsonObject> branches(String tag, List<JsonObject> objects) {
        var branches = new LinkedHashMap<String, JsonObject>();
        for (var object : objects) {
            var discriminator = member(member(object, "properties"), tag);
            if (!(member(discriminator, "const") instanceof JsonString label)
                    || !textual(member(discriminator, "type"))
                    || !(member(object, "required") instanceof JsonArray required)
                    || !required.elements().contains(new JsonString(tag))
                    || branches.putIfAbsent(label.value(), object) != null) {
                return null;
            }
        }
        return branches;
    }
}
