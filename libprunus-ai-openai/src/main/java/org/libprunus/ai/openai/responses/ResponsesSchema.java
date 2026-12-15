package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.member;
import static org.libprunus.ai.openai.responses.ResponsesJson.string;

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.cache.CacheBlockBytes.ToolBlock;
import org.libprunus.ai.catalog.SchemaFeature;
import org.libprunus.ai.request.FunctionTool;
import org.libprunus.ai.schema.Strictness;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonBoolean;
import org.libprunus.json.JsonLimits;
import org.libprunus.json.JsonNull;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonTreeGate;
import org.libprunus.json.JsonTreeResult;
import org.libprunus.json.JsonValue;

final class ResponsesSchema {
    enum Keyword {
        TYPE("type", Optional.empty()),
        ANY_OF("anyOf", Optional.empty()),
        ONE_OF("oneOf", Optional.empty()),
        REF("$ref", Optional.empty()),
        DEFS("$defs", Optional.empty()),
        MINIMUM("minimum", Optional.empty()),
        MAXIMUM("maximum", Optional.empty()),
        MIN_LENGTH("minLength", Optional.empty()),
        MAX_LENGTH("maxLength", Optional.empty()),
        MIN_ITEMS("minItems", Optional.empty()),
        MAX_ITEMS("maxItems", Optional.empty()),
        FORMAT("format", Optional.empty()),
        PROPERTIES("properties", Optional.empty()),
        REQUIRED("required", Optional.of(SchemaFeature.REQUIRED)),
        ADDITIONAL_PROPERTIES("additionalProperties", Optional.of(SchemaFeature.CLOSED_PROPERTIES)),
        ITEMS("items", Optional.of(SchemaFeature.ITEMS)),
        CONST("const", Optional.of(SchemaFeature.CONST)),
        ENUM("enum", Optional.of(SchemaFeature.ENUM)),
        DESCRIPTION("description", Optional.empty()),
        TITLE("title", Optional.empty()),
        UNKNOWN;

        private static final Map<String, Keyword> BY_SPELLING =
                ResponsesWireKinds.index(values(), keyword -> keyword.spelling);
        private static final Set<Keyword> LIMITS =
                EnumSet.of(MINIMUM, MAXIMUM, MIN_LENGTH, MAX_LENGTH, MIN_ITEMS, MAX_ITEMS, FORMAT);
        private final @Nullable String spelling;
        private final Optional<SchemaFeature> feature;

        Keyword(String spelling, Optional<SchemaFeature> feature) {
            this.spelling = spelling;
            this.feature = feature;
        }

        Keyword() {
            spelling = null;
            feature = Optional.empty();
        }

        static Keyword of(String spelling) {
            return BY_SPELLING.getOrDefault(spelling, UNKNOWN);
        }

        boolean limit() {
            return LIMITS.contains(this);
        }
    }

    private enum Kind {
        OBJECT("object"),
        ARRAY("array"),
        STRING("string"),
        INTEGER("integer"),
        NUMBER("number"),
        BOOLEAN("boolean"),
        NULL("null");

        private static final Map<String, Kind> BY_NAME = index();
        private final String spelling;

        Kind(String spelling) {
            this.spelling = spelling;
        }

        private static Map<String, Kind> index() {
            var kinds = new HashMap<String, Kind>();
            for (var kind : values()) {
                kinds.put(kind.spelling, kind);
            }
            return Map.copyOf(kinds);
        }

        static @Nullable Kind of(JsonObject schema) {
            String type = string(schema, "type");
            return type == null ? null : BY_NAME.get(type);
        }

        boolean matches(JsonValue value) {
            return switch (this) {
                case OBJECT -> value instanceof JsonObject;
                case ARRAY -> value instanceof JsonArray;
                case STRING -> value instanceof JsonString;
                case BOOLEAN -> value instanceof JsonBoolean;
                case NULL -> value == JsonNull.NULL;
                case NUMBER -> value instanceof JsonNumber;
                case INTEGER ->
                    value instanceof JsonNumber number
                            && decimal(number).stripTrailingZeros().scale() <= 0;
            };
        }
    }

    private ResponsesSchema() {}

    enum Support {
        SUPPORTED,
        TOO_LARGE,
        UNSUPPORTED
    }

    static Support check(JsonValue root, Strictness strictness, int budget, Set<SchemaFeature> supported) {
        return check(root, strictness, budget, supported, Source.PLAIN);
    }

    private enum Source {
        PLAIN,
        TYPED,
        FUNCTION
    }

    static Support checkTool(FunctionTool tool, ToolBlock block, int budget, Set<SchemaFeature> supported) {
        var source = tool.inputRoot().isPresent() ? Source.TYPED : Source.FUNCTION;
        return check(block.inputSchema(), block.strictness(), budget, supported, source);
    }

    private static Support check(
            JsonValue root, Strictness strictness, int budget, Set<SchemaFeature> supported, Source source) {
        if (JsonTreeGate.check(root, new JsonLimits(budget, new JsonLimits().maxContainerDepth()), List.of())
                instanceof JsonTreeResult.Rejected rejected) {
            return rejected.kind() == JsonTreeResult.Kind.TEXT_LENGTH ? Support.TOO_LARGE : Support.UNSUPPORTED;
        }
        return root instanceof JsonObject schema
                        && Kind.of(schema) == Kind.OBJECT
                        && supported(schema, strictness, supported, source)
                ? Support.SUPPORTED
                : Support.UNSUPPORTED;
    }

    static void checkSchema(JsonObject schema, Strictness strictness, Set<SchemaFeature> supported) {
        if (!supported(schema, strictness, supported, Source.PLAIN)) {
            throw new IllegalArgumentException("Unsupported Responses schema");
        }
    }

    private static boolean supported(
            JsonObject schema, Strictness strictness, Set<SchemaFeature> supported, Source source) {
        ResponsesDefinitions definitions =
                source == Source.FUNCTION ? ResponsesDefinitions.of(schema) : ResponsesDefinitions.NONE;
        if (definitions == null) {
            return false;
        }
        var pending = new ArrayDeque<JsonObject>();
        pending.push(schema);
        definitions.bodies().forEach(pending::push);
        while (!pending.isEmpty()) {
            JsonObject current = pending.pop();
            Kind kind = Kind.of(current);
            if (kind == null && source != Source.PLAIN) {
                if (!untyped(current, strictness, source, definitions, pending)) return false;
                continue;
            }
            if (kind == null || kind == Kind.OBJECT && !supported.contains(SchemaFeature.OBJECT)) {
                return false;
            }
            var names = EnumSet.noneOf(Keyword.class);
            for (var field : current.members()) {
                var keyword = Keyword.of(field.name());
                names.add(keyword);
                if (keyword.feature.isPresent() && !supported.contains(keyword.feature.get())) {
                    return false;
                }
                switch (keyword) {
                    case TYPE -> {}
                    case PROPERTIES, REQUIRED, ADDITIONAL_PROPERTIES -> {
                        if (kind != Kind.OBJECT) {
                            return false;
                        }
                    }
                    case ITEMS -> {
                        if (kind != Kind.ARRAY || !(field.value() instanceof JsonObject child)) {
                            return false;
                        }
                        pending.push(child);
                    }
                    case CONST -> {
                        if (!scalar(kind, field.value())) {
                            return false;
                        }
                    }
                    case ENUM -> {
                        if (!(field.value() instanceof JsonArray options)
                                || options.elements().isEmpty()
                                || !options.elements().stream().allMatch(value -> scalar(kind, value))) {
                            return false;
                        }
                    }
                    case DESCRIPTION, TITLE -> {
                        if (!(field.value() instanceof JsonString)) {
                            return false;
                        }
                    }
                    case DEFS -> {
                        if (source != Source.FUNCTION || current != schema) {
                            return false;
                        }
                    }
                    case ANY_OF,
                            ONE_OF,
                            REF,
                            MINIMUM,
                            MAXIMUM,
                            MIN_LENGTH,
                            MAX_LENGTH,
                            MIN_ITEMS,
                            MAX_ITEMS,
                            FORMAT,
                            UNKNOWN -> {
                        return false;
                    }
                }
            }
            if (kind == Kind.ARRAY && !names.contains(Keyword.ITEMS)
                    || kind == Kind.OBJECT && !objectSupported(current, pending, strictness)) {
                return false;
            }
        }
        return true;
    }

    private static boolean untyped(
            JsonObject node,
            Strictness strictness,
            Source source,
            ResponsesDefinitions definitions,
            ArrayDeque<JsonObject> pending) {
        var alternatives = member(node, "anyOf");
        var reference = member(node, "$ref");
        if (alternatives instanceof JsonArray list) {
            if (list.elements().isEmpty() || reference != null) return false;
            for (var alternative : list.elements()) {
                if (!(alternative instanceof JsonObject child)) return false;
                pending.push(child);
            }
        } else if (alternatives != null) {
            return false;
        } else if (reference != null) {
            if (source != Source.FUNCTION
                    || !(reference instanceof JsonString text)
                    || definitions.resolve(text.value()) == null) return false;
        } else if (strictness != Strictness.RELAXED) {
            return false;
        }
        for (var field : node.members()) {
            var keyword = Keyword.of(field.name());
            if (keyword != Keyword.ANY_OF
                    && keyword != Keyword.REF
                    && !(keyword == Keyword.DESCRIPTION && field.value() instanceof JsonString)) return false;
        }
        return true;
    }

    private static boolean objectSupported(JsonObject schema, ArrayDeque<JsonObject> pending, Strictness strictness) {
        var properties = member(schema, "properties");
        var declared = new HashSet<String>();
        if (properties != null) {
            if (!(properties instanceof JsonObject object)) {
                return false;
            }
            for (var property : object.members()) {
                declared.add(property.name());
                if (!(property.value() instanceof JsonObject child)) {
                    return false;
                }
                pending.push(child);
            }
        }
        var required = member(schema, "required");
        var requiredNames = new HashSet<String>();
        if (required != null) {
            if (!(required instanceof JsonArray array)) {
                return false;
            }
            for (var item : array.elements()) {
                if (!(item instanceof JsonString name)
                        || !declared.contains(name.value())
                        || !requiredNames.add(name.value())) {
                    return false;
                }
            }
        }
        var additional = member(schema, "additionalProperties");
        return !(additional != null && additional != JsonBoolean.FALSE
                || strictness == Strictness.STRICT
                        && (additional != JsonBoolean.FALSE || !requiredNames.equals(declared)));
    }

    private record Check(JsonObject schema, JsonValue value) {}

    static boolean accepts(JsonObject schema, JsonValue value) {
        var pending = new ArrayDeque<Check>();
        pending.push(new Check(schema, value));
        while (!pending.isEmpty()) {
            var current = pending.pop();
            var rule = current.schema();
            var actual = current.value();
            if (!Objects.requireNonNull(Kind.of(rule)).matches(actual)) {
                return false;
            }
            var constant = member(rule, "const");
            if (constant != null && !equalScalar(constant, actual)) {
                return false;
            }
            if (member(rule, "enum") instanceof JsonArray options
                    && options.elements().stream().noneMatch(option -> equalScalar(option, actual))) {
                return false;
            }
            if (actual instanceof JsonObject object) {
                var declared = declaredProperties(member(rule, "properties"));
                if (member(rule, "required") instanceof JsonArray required
                        && !required.elements().isEmpty()) {
                    var present = new HashSet<String>();
                    for (var field : object.members()) {
                        present.add(field.name());
                    }
                    for (var name : required.elements()) {
                        if (!present.contains(((JsonString) name).value())) {
                            return false;
                        }
                    }
                }
                boolean closed = member(rule, "additionalProperties") == JsonBoolean.FALSE;
                for (var field : object.members()) {
                    if (declared.get(field.name()) instanceof JsonObject child) {
                        pending.push(new Check(child, field.value()));
                    } else if (closed) {
                        return false;
                    }
                }
            } else if (actual instanceof JsonArray array && member(rule, "items") instanceof JsonObject child) {
                array.elements().forEach(item -> pending.push(new Check(child, item)));
            }
        }
        return true;
    }

    private static Map<String, JsonValue> declaredProperties(@Nullable JsonValue properties) {
        var declared = new HashMap<String, JsonValue>();
        if (properties instanceof JsonObject object) {
            for (var property : object.members()) {
                declared.putIfAbsent(property.name(), property.value());
            }
        }
        return declared;
    }

    private static BigDecimal decimal(JsonNumber value) {
        return new BigDecimal(value.literal());
    }

    static boolean equalScalar(JsonValue left, JsonValue right) {
        return left instanceof JsonNumber first && right instanceof JsonNumber second
                ? decimal(first).compareTo(decimal(second)) == 0
                : left.equals(right);
    }

    static @Nullable String scalarType(JsonValue value) {
        for (var kind : List.of(Kind.STRING, Kind.BOOLEAN, Kind.INTEGER, Kind.NUMBER, Kind.NULL)) {
            if (kind.matches(value)) return kind.spelling;
        }
        return null;
    }

    static boolean hasType(String spelling, JsonValue value) {
        var kind = Kind.BY_NAME.get(spelling);
        return kind != null && kind.matches(value);
    }

    private static boolean scalar(Kind kind, JsonValue value) {
        return kind != Kind.ARRAY && kind != Kind.OBJECT && kind.matches(value);
    }
}
