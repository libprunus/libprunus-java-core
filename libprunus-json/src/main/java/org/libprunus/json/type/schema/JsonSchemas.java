package org.libprunus.json.type.schema;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import org.libprunus.core.decimal.DecimalCalculation;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonBoolean;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;
import org.libprunus.json.type.TypePlan;
import org.libprunus.json.type.TypePlan.Kind;
import org.libprunus.json.type.TypePlan.Pointer;
import org.libprunus.json.type.TypePlan.Shape;

public final class JsonSchemas {
    private static final String DIALECT = "https://json-schema.org/draft/2020-12/schema";
    private static final String END = "(?![\\s\\S])";
    private final TypePlan plan;
    private final Map<String, Shape> definitions = new LinkedHashMap<>();
    private final Map<Pointer, String> docs = new LinkedHashMap<>();
    private final Set<String> kinds = new LinkedHashSet<>();

    private JsonSchemas(RootSchema root) {
        plan = root.plan();
        visit(plan.root(), true);
    }

    private void visit(Shape shape, boolean named) {
        if (named && definitions.putIfAbsent(shape.name(), shape) != null) return;
        kinds.add(shape.kind().spelling());
        if (shape.attributes().get("doc") instanceof JsonString doc) docs.put(shape.site(), doc.value());
        if (shape.kind() == Kind.REF) visit(plan.named(shape.text("ref", "")), true);
        for (var child : shape.fields().values()) visit(child, false);
        for (var branch : shape.variants().values()) visit(branch, false);
    }

    public static JsonObject project(RootSchema root) {
        var source = new JsonSchemas(root);
        var definitions = new ArrayList<JsonMember>();
        source.definitions.forEach((name, shape) -> definitions.add(new JsonMember(name, project(shape))));
        return object(
                "$schema",
                DIALECT,
                "$defs",
                new JsonObject(definitions),
                "$ref",
                reference(root.plan().root().name()));
    }

    public static RootSchema.Guides guides(RootSchema root) {
        var source = new JsonSchemas(root);
        var sections = new ArrayList<String>();
        sections.add("## Values\nRead each value according to its declared type.");
        for (Kind kind : Kind.values()) {
            if (!source.kinds.contains(kind.spelling())) continue;
            switch (kind) {
                case OBJECT ->
                    sections.add("## Objects\nSupply required members. Names beginning with @ carry comments.");
                case VARIANT ->
                    sections.add("## Variants\nChoose one tag and use only that branch and the shared members.");
                case REF -> {}
                case TEXT -> sections.add("## Text\nCount Unicode code points against the declared length.");
                case INTEGER -> sections.add("## Integers\nUse whole numbers without a decimal point or exponent.");
                case BOOLEAN -> sections.add("## Booleans\nUse true or false.");
                case DECIMAL -> sections.add("## Decimals\nUse a decimal string. Trailing zeros are preserved.");
                case DATE -> sections.add("## Dates\nUse a valid date in YYYY-MM-DD form.");
                case MOMENT -> sections.add("## Moments\nInclude the time and its UTC offset.");
                case CHOICE ->
                    sections.add(
                            "## Choices\nUse the option text exactly. Keep multiple choices in declaration order.");
                case FILE ->
                    sections.add("## Files\nSupply name, size and ref. Follow the declared endings and byte limit.");
                case ANY -> sections.add("## Any JSON value\nStay within the input budget.");
            }
        }
        return new RootSchema.Guides(List.copyOf(source.kinds), sections, source.docs);
    }

    private static String reference(String name) {
        String escaped = Pointer.root().child(name).text().substring(1);
        return "#/$defs/"
                + java.net.URLEncoder.encode(escaped, java.nio.charset.StandardCharsets.UTF_8)
                        .replace("+", "%20")
                        .replace("%7E", "~")
                        .replace("*", "%2A");
    }

    private static JsonObject project(Shape shape) {
        JsonObject result = switch (shape.kind()) {
            case OBJECT -> properties(shape, Optional.empty());
            case REF -> object("$ref", reference(shape.text("ref", "")));
            case ANY -> object();
            case INTEGER -> withBounds(shape);
            case BOOLEAN -> object("type", "boolean");
            case TEXT -> {
                var limit = Objects.requireNonNull(
                        shape.attributes().get("max_length"), "A compiled text type requires a length bound");
                yield shape.flag("one_line")
                        ? object("type", "string", "maxLength", limit, "pattern", TypePlan.singleLinePattern())
                        : object("type", "string", "maxLength", limit);
            }
            case DECIMAL -> object("type", "string", "pattern", DecimalCalculation.PATTERN);
            case DATE -> object("type", "string", "format", "date");
            case MOMENT -> object("type", "string", "format", "date-time");
            case FILE -> file(shape);
            case CHOICE -> choice(shape);
            case VARIANT -> variant(shape);
        };
        if (shape.many() > 0) {
            var limit =
                    Objects.requireNonNull(shape.attributes().get("many"), "A compiled array requires an item bound");
            result = object("type", "array", "items", result, "maxItems", limit);
            if (!shape.optional()) result = add(result, "minItems", new JsonNumber("1"));
            if (shape.flag("unique")) result = add(result, "uniqueItems", JsonBoolean.TRUE);
        }
        if (shape.attributes().containsKey("default"))
            result = add(result, "default", shape.attributes().get("default"));
        if (shape.attributes().containsKey("doc"))
            result = add(result, "description", shape.attributes().get("doc"));
        return result;
    }

    private static JsonObject withBounds(Shape shape) {
        var result = object("type", "integer");
        if (shape.attributes().containsKey("min"))
            result = add(result, "minimum", shape.attributes().get("min"));
        if (shape.attributes().containsKey("max"))
            result = add(result, "maximum", shape.attributes().get("max"));
        return result;
    }

    private static JsonObject properties(Shape shape, Optional<String> discriminator) {
        var fields = new ArrayList<JsonMember>();
        var required = new ArrayList<JsonValue>();
        discriminator.ifPresent(tag -> {
            fields.add(new JsonMember(tag, object("const", shape.name())));
            required.add(new JsonString(tag));
        });
        for (var field : shape.fields().values()) {
            fields.add(new JsonMember(field.name(), project(field)));
            if (!field.optional()) required.add(new JsonString(field.name()));
        }
        return closed(new JsonObject(fields), new JsonArray(required));
    }

    private static JsonObject variant(Shape shape) {
        var branches = new ArrayList<JsonValue>();
        for (var branch : shape.variants().values()) {
            var result = shape.attributes().containsKey("tag")
                    ? properties(branch, Optional.of(shape.text("tag", "variant")))
                    : closed(
                            object(
                                    "variant",
                                    object("const", branch.name()),
                                    "fields",
                                    properties(branch, Optional.empty())),
                            strings("variant", "fields"));
            if (branch.attributes().containsKey("doc"))
                result = add(result, "description", branch.attributes().get("doc"));
            branches.add(result);
        }
        return object("oneOf", new JsonArray(branches));
    }

    private static JsonObject choice(Shape shape) {
        var options = new ArrayList<JsonValue>();
        var choices = (JsonArray)
                Objects.requireNonNull(shape.attributes().get("options"), "A compiled choice requires options");
        for (var item : choices.elements()) {
            var entry = (JsonObject) item;
            var alternative = object("const", TypePlan.member(entry, "option").orElseThrow());
            var note = TypePlan.member(entry, "note");
            if (note.isPresent()) alternative = add(alternative, "description", note.get());
            options.add(alternative);
        }
        if (shape.attributes().containsKey("own_answer"))
            options.add(object(
                    "type",
                    "object",
                    "properties",
                    object(
                            "own_answer",
                            object(
                                    "type",
                                    "string",
                                    "maxLength",
                                    shape.attributes().get("own_answer"))),
                    "required",
                    strings("own_answer"),
                    "additionalProperties",
                    JsonBoolean.FALSE));
        return object("oneOf", new JsonArray(options));
    }

    private static JsonObject file(Shape shape) {
        StringJoiner endings = new StringJoiner("|");
        var allowed = (JsonArray) Objects.requireNonNull(
                shape.attributes().get("endings"), "A compiled file type requires an endings array");
        var maximum = Objects.requireNonNull(
                shape.attributes().get("max_bytes"), "A compiled file type requires a size bound");
        for (var value : allowed.elements()) {
            var pattern = new StringBuilder();
            for (char c : ((JsonString) value).value().toCharArray()) {
                if (Character.isLetter(c))
                    pattern.append('[')
                            .append(Character.toLowerCase(c))
                            .append(Character.toUpperCase(c))
                            .append(']');
                else pattern.append("\\x").append(HexFormat.of().toHexDigits((byte) c));
            }
            endings.add(pattern);
        }
        return closed(
                object(
                        "name",
                        object(
                                "type",
                                "string",
                                "maxLength",
                                new JsonNumber(Integer.toString(TypePlan.fileNameLimit())),
                                "pattern",
                                "^.*\\.(?:" + endings + ")" + END),
                        "size",
                        object("type", "integer", "minimum", new JsonNumber("0"), "maximum", maximum),
                        "ref",
                        object(
                                "type",
                                "string",
                                "maxLength",
                                new JsonNumber(Integer.toString(TypePlan.fileReferenceLimit())),
                                "pattern",
                                TypePlan.singleLinePattern())),
                strings("name", "size", "ref"));
    }

    private static JsonObject closed(JsonObject properties, JsonArray required) {
        return object(
                "type",
                "object",
                "properties",
                properties,
                "required",
                required,
                "patternProperties",
                object("^@", object()),
                "additionalProperties",
                JsonBoolean.FALSE);
    }

    private static JsonArray strings(String... names) {
        return new JsonArray(
                Arrays.stream(names).<JsonValue>map(JsonString::new).toList());
    }

    private static JsonObject add(JsonObject object, String name, JsonValue value) {
        var members = new ArrayList<>(object.members());
        members.add(new JsonMember(name, value));
        return new JsonObject(members);
    }

    private static JsonObject object(Object... pairs) {
        var fields = new ArrayList<JsonMember>();
        for (int index = 0; index < pairs.length; index += 2) {
            Object value = pairs[index + 1];
            fields.add(new JsonMember(
                    (String) pairs[index], value instanceof String text ? new JsonString(text) : (JsonValue) value));
        }
        return new JsonObject(fields);
    }
}
