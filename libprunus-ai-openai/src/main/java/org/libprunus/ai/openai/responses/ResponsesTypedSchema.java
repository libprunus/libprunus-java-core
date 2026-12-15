package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.encode;
import static org.libprunus.ai.openai.responses.ResponsesJson.field;
import static org.libprunus.ai.openai.responses.ResponsesJson.member;
import static org.libprunus.ai.openai.responses.ResponsesJson.object;
import static org.libprunus.ai.openai.responses.ResponsesJson.requireTree;
import static org.libprunus.ai.openai.responses.ResponsesJson.string;
import static org.libprunus.ai.openai.responses.ResponsesJson.text;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.libprunus.ai.request.FunctionTool;
import org.libprunus.ai.schema.Strictness;
import org.libprunus.ai.schema.ToolSchemaProjection;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonBoolean;
import org.libprunus.json.JsonLimits;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;
import org.libprunus.json.type.TypePlan;
import org.libprunus.json.type.TypePlan.Shape;

final class ResponsesTypedSchema {
    static final String DESCRIPTION_VERSION = "Value constraints v1 ";
    static final String VARIANT_FIELDS = "fields";
    private static final String DESCRIPTION = "description";
    private static final JsonObject ABSENT = object(field("type", "null"));
    private static final JsonObject STRING = object(field("type", "string"));
    private static final JsonNumber ZERO = new JsonNumber("0");
    private final TypePlan plan;
    private final Strictness strictness;
    private final Set<Shape> active = new HashSet<>();
    private final int depthLimit;
    private int remaining;
    private int nodes;

    private ResponsesTypedSchema(FunctionTool tool, int budget) {
        plan = tool.inputRoot().orElseThrow().plan();
        strictness = tool.strictness();
        remaining = budget;
        nodes = plan.budget().items();
        depthLimit = Math.min(
                new JsonLimits().maxContainerDepth(), plan.budget().json().maxContainerDepth());
    }

    static ToolSchemaProjection project(FunctionTool tool, int budget) {
        var projection = new ResponsesTypedSchema(tool, budget);
        var parameters = projection.schema(projection.plan.root());
        requireTree(parameters, budget);
        return new ToolSchemaProjection(parameters, projection.strictness, List.of());
    }

    static String discriminatorName(Shape shape) {
        return shape.text("tag", "variant");
    }

    static boolean introducesNull(Shape field, Strictness strictness) {
        return strictness == Strictness.STRICT && field.optional();
    }

    static boolean belowIntegerFloor(JsonNumber number) {
        return number.literal().startsWith("-") && !number.literal().equals("-0");
    }

    private void charge(int cost) {
        if (cost > remaining) throw new IllegalArgumentException("Function schema exceeds the request budget");
        remaining -= cost;
    }

    private JsonObject schema(Shape shape) {
        if (--nodes < 0 || active.size() >= depthLimit || !active.add(shape)) {
            throw new IllegalArgumentException("Recursive or excessive function schema");
        }
        charge(2);
        var result = switch (shape.kind()) {
            case REF -> schema(plan.named(shape.text("ref", "")));
            case OBJECT -> properties(shape, Optional.empty());
            case VARIANT -> variant(shape);
            case CHOICE -> choice(shape);
            case BOOLEAN -> object(field("type", "boolean"));
            case INTEGER -> object(field("type", "integer"));
            case DATE, MOMENT, DECIMAL, TEXT -> STRING;
            case FILE -> throw new IllegalArgumentException("Function requires a scoped file resolver");
            case ANY -> {
                if (strictness != Strictness.RELAXED) {
                    throw new IllegalArgumentException("Unconstrained function requires relaxed mode");
                }
                yield object();
            }
        };
        active.remove(shape);
        if (shape.many() > 0) result = object(field("type", "array"), new JsonMember("items", result));
        return describe(result, shape);
    }

    private JsonObject properties(Shape shape, Optional<String> tag) {
        var fields = new ArrayList<JsonMember>();
        var required = new ArrayList<JsonValue>();
        tag.ifPresent(name -> {
            fields.add(new JsonMember(name, discriminator(shape)));
            required.add(new JsonString(name));
        });
        for (var child : shape.fields().values()) {
            charge(child.name().length());
            var value = schema(child);
            if (strictness == Strictness.STRICT || !child.optional()) required.add(new JsonString(child.name()));
            if (introducesNull(child, strictness)) value = union(List.of(value, ABSENT));
            fields.add(new JsonMember(child.name(), value));
        }
        return closed(fields, required);
    }

    private static JsonObject closed(List<JsonMember> fields, List<JsonValue> required) {
        return object(
                field("type", "object"),
                new JsonMember("properties", new JsonObject(fields)),
                new JsonMember("required", new JsonArray(required)),
                new JsonMember("additionalProperties", JsonBoolean.FALSE));
    }

    private static JsonObject discriminator(Shape branch) {
        return object(field("type", "string"), field("const", branch.name()));
    }

    private static JsonObject union(List<JsonValue> alternatives) {
        return object(new JsonMember("anyOf", new JsonArray(alternatives)));
    }

    private JsonObject variant(Shape shape) {
        var choices = new ArrayList<JsonValue>();
        var tag = discriminatorName(shape);
        for (var branch : shape.variants().values()) {
            charge(tag.length());
            charge(branch.name().length());
            var option = shape.attributes().containsKey("tag")
                    ? properties(branch, Optional.of(tag))
                    : closed(
                            List.of(
                                    new JsonMember(tag, discriminator(branch)),
                                    new JsonMember(VARIANT_FIELDS, properties(branch, Optional.empty()))),
                            List.of(new JsonString(tag), new JsonString(VARIANT_FIELDS)));
            choices.add(describe(option, branch));
        }
        return union(choices);
    }

    private JsonObject choice(Shape shape) {
        var choices = new ArrayList<JsonValue>();
        var options = (JsonArray) Objects.requireNonNull(shape.attributes().get("options"));
        for (var item : options.elements()) {
            var label =
                    (JsonString) TypePlan.member((JsonObject) item, "option").orElseThrow();
            charge(label.value().length());
            choices.add(label);
        }
        var enumeration = object(field("type", "string"), new JsonMember("enum", new JsonArray(choices)));
        if (!shape.attributes().containsKey("own_answer")) return enumeration;
        var own = closed(List.of(new JsonMember("own_answer", STRING)), List.of(new JsonString("own_answer")));
        return union(List.of(enumeration, own));
    }

    private JsonObject describe(JsonObject schema, Shape shape) {
        var notes = new ArrayList<JsonMember>();
        var attributes = shape.attributes();
        for (var key : List.of("max_length", "one_line", "max", "unique", "default", "own_answer", "domain")) {
            var value = attributes.get(key);
            if (value != null) notes.add(new JsonMember(key, value));
        }
        if (shape.many() > 0) {
            notes.add(new JsonMember("maxItems", new JsonNumber(Integer.toString(shape.many()))));
            if (!shape.optional()) notes.add(new JsonMember("minItems", new JsonNumber("1")));
        }
        switch (shape.kind()) {
            case INTEGER -> {
                var min = (JsonNumber) attributes.getOrDefault("min", ZERO);
                notes.add(new JsonMember("min", belowIntegerFloor(min) ? ZERO : min));
            }
            case DATE -> notes.add(field("format", "date"));
            case MOMENT -> notes.add(field("format", "date-time"));
            case DECIMAL -> notes.add(field("format", "decimal"));
            case CHOICE -> {
                var options = (JsonArray) Objects.requireNonNull(attributes.get("options"));
                if (options.elements().stream().anyMatch(item -> member(item, "note") != null)) {
                    notes.add(new JsonMember("options", options));
                }
                if (shape.many() > 0 && !shape.flag("unique")) notes.add(field("order", "declaration"));
            }
            case ANY, REF, BOOLEAN, VARIANT, OBJECT, TEXT, FILE -> {}
        }
        String doc = shape.text("doc", "");
        if (doc.isEmpty() && notes.isEmpty()) return schema;
        var description = new StringBuilder();
        String inherited = string(schema, DESCRIPTION);
        if (inherited != null) description.append(inherited).append('\n');
        charge(doc.length());
        description.append(doc);
        if (!notes.isEmpty()) {
            charge(DESCRIPTION_VERSION.length());
            if (remaining == 0) throw new IllegalArgumentException("Insufficient description budget");
            var details = encode(new JsonObject(notes), remaining);
            charge(details.size());
            if (!doc.isEmpty()) description.append('\n');
            description.append(DESCRIPTION_VERSION).append(text(details));
        }
        var fields = new ArrayList<JsonMember>();
        for (var entry : schema.members()) {
            if (!DESCRIPTION.equals(entry.name())) fields.add(entry);
        }
        fields.add(field(DESCRIPTION, description.toString()));
        return new JsonObject(fields);
    }
}
