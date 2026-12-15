package org.libprunus.ai.schema;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;

public record ToolSchemaProjection(JsonValue schema, Strictness strictness, List<String> hints) {
    public ToolSchemaProjection {
        hints = List.copyOf(hints);
    }

    public static ToolSchemaProjection project(JsonValue schema, Strictness requested, Set<String> unsupported) {
        var projection = new Projection(unsupported);
        var result = projection.translate(schema);
        return new ToolSchemaProjection(
                result, projection.unconstrainedSchemaSeen ? Strictness.RELAXED : requested, projection.hints);
    }

    private static final class Projection {
        private final Set<String> unsupported;
        private final List<String> hints = new ArrayList<>();
        private boolean unconstrainedSchemaSeen;

        private Projection(Set<String> unsupported) {
            this.unsupported = unsupported;
        }

        private JsonValue translate(JsonValue schema) {
            if (!(schema instanceof JsonObject object)) {
                return schema;
            }
            var result = new ArrayList<JsonMember>();
            var description = new StringBuilder();
            boolean constrained = false;
            for (var member : object.members()) {
                String name = member.name();
                var value = member.value();
                if (unsupported.contains(name)) {
                    var hint = name + " " + literal(value);
                    hints.add(hint);
                    description.append(' ').append(hint);
                    continue;
                }
                switch (name) {
                    case "description" -> description.insert(0, literal(value));
                    case "properties", "$defs" -> {
                        if (value instanceof JsonObject properties) {
                            value = new JsonObject(properties.members().stream()
                                    .map(item -> new JsonMember(item.name(), translate(item.value())))
                                    .toList());
                        }
                        result.add(new JsonMember(name, value));
                    }
                    case "items" -> result.add(new JsonMember(name, translate(value)));
                    case "anyOf", "oneOf", "allOf" -> {
                        constrained = true;
                        if (value instanceof JsonArray alternatives) {
                            value = new JsonArray(alternatives.elements().stream()
                                    .map(this::translate)
                                    .toList());
                        }
                        result.add(new JsonMember(name, value));
                    }
                    case "type", "enum", "const", "$ref" -> {
                        constrained = true;
                        result.add(member);
                    }
                    default -> result.add(member);
                }
            }
            unconstrainedSchemaSeen |= !constrained;
            if (!description.isEmpty()) {
                result.add(new JsonMember(
                        "description", new JsonString(description.toString().stripLeading())));
            }
            return new JsonObject(result);
        }

        private static String literal(JsonValue value) {
            return value instanceof JsonString string
                    ? string.value()
                    : value instanceof org.libprunus.json.JsonNumber number ? number.literal() : value.toString();
        }
    }
}
