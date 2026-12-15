package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.member;
import static org.libprunus.ai.openai.responses.ResponsesJson.string;

import java.util.ArrayList;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.request.FunctionTool;
import org.libprunus.ai.schema.Strictness;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonNull;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonValue;
import org.libprunus.json.type.TypePlan;
import org.libprunus.json.type.TypePlan.Shape;
import org.libprunus.json.type.schema.RootSchema;

final class ResponsesArguments {
    private final TypePlan plan;
    private final Strictness strictness;

    private ResponsesArguments(RootSchema root, Strictness strictness) {
        plan = root.plan();
        this.strictness = strictness;
    }

    static @Nullable JsonObject read(@Nullable FunctionTool tool, @Nullable JsonValue input) {
        if (tool == null || !(input instanceof JsonObject object)) return null;
        if (tool.inputRoot().isEmpty()) {
            return tool.inputSchema() instanceof JsonObject schema && ResponsesOriginalSchema.accepts(schema, object)
                    ? object
                    : null;
        }
        var root = tool.inputRoot().orElseThrow();
        var reader = new ResponsesArguments(root, tool.strictness());
        var restored = reader.value(reader.plan.root(), object);
        return restored instanceof JsonObject arguments && valid(root, arguments) ? arguments : null;
    }

    static boolean valid(RootSchema root, JsonValue value) {
        var plan = root.plan();
        var options = TypePlan.ReadOptions.of(plan.budget());
        return plan.validate(plan.input(value, options), options) instanceof TypePlan.Valid;
    }

    private @Nullable JsonValue value(Shape shape, JsonValue input) {
        if (shape.many() == 0) return scalar(shape, input);
        if (!(input instanceof JsonArray array) || array.elements().size() > shape.many()) return null;
        var elements = new ArrayList<JsonValue>(array.elements().size());
        for (var item : array.elements()) {
            var element = scalar(shape, item);
            if (element == null) return null;
            elements.add(element);
        }
        return new JsonArray(elements);
    }

    private @Nullable JsonValue scalar(Shape shape, JsonValue input) {
        return switch (shape.kind()) {
            case REF -> value(plan.named(shape.text("ref", "")), input);
            case OBJECT -> input instanceof JsonObject object ? fields(shape, object, Optional.empty()) : null;
            case VARIANT -> input instanceof JsonObject object ? variant(shape, object) : null;
            case INTEGER ->
                input instanceof JsonNumber number && ResponsesTypedSchema.belowIntegerFloor(number) ? null : input;
            case FILE -> null;
            case ANY, TEXT, BOOLEAN, DECIMAL, DATE, MOMENT, CHOICE -> input;
        };
    }

    private @Nullable JsonObject fields(Shape shape, JsonObject object, Optional<String> tag) {
        if (strictness == Strictness.STRICT
                && object.members().size() != shape.fields().size() + (tag.isPresent() ? 1 : 0)) return null;
        var entries = new ArrayList<JsonMember>(object.members().size());
        for (var entry : object.members()) {
            if (tag.filter(entry.name()::equals).isPresent()) {
                entries.add(entry);
                continue;
            }
            var field = shape.fields().get(entry.name());
            if (field == null) return null;
            if (ResponsesTypedSchema.introducesNull(field, strictness) && entry.value() == JsonNull.NULL) continue;
            var value = value(field, entry.value());
            if (value == null) return null;
            entries.add(new JsonMember(entry.name(), value));
        }
        return new JsonObject(entries);
    }

    private @Nullable JsonObject variant(Shape shape, JsonObject input) {
        var tag = ResponsesTypedSchema.discriminatorName(shape);
        var name = string(input, tag);
        var branch = name == null ? null : shape.variants().get(name);
        if (branch == null) return null;
        if (shape.attributes().containsKey("tag")) return fields(branch, input, Optional.of(tag));
        if (input.members().size() != 2
                || !(member(input, ResponsesTypedSchema.VARIANT_FIELDS) instanceof JsonObject body)) return null;
        var restored = fields(branch, body, Optional.empty());
        if (restored == null) return null;
        var result = new ArrayList<JsonMember>(2);
        for (var entry : input.members()) {
            result.add(entry.name().equals(tag) ? entry : new JsonMember(entry.name(), restored));
        }
        return new JsonObject(result);
    }
}
