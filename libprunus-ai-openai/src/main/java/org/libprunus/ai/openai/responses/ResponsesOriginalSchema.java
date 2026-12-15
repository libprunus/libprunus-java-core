package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.member;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonBoolean;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;

final class ResponsesOriginalSchema {
    private static final List<String> CHOICE_KEYWORDS = List.of("oneOf", "anyOf");

    private ResponsesOriginalSchema() {}

    private enum Format {
        DATE("date") {
            @Override
            void parse(String text) {
                LocalDate.parse(text);
            }
        },
        DATE_TIME("date-time") {
            @Override
            void parse(String text) {
                OffsetDateTime.parse(text);
            }
        };

        private static final Map<String, Format> BY_SPELLING =
                ResponsesWireKinds.index(values(), format -> format.spelling);
        private final String spelling;

        Format(String spelling) {
            this.spelling = spelling;
        }

        abstract void parse(String text);
    }

    private record Check(JsonObject schema, JsonValue value) {}

    static boolean accepts(JsonObject schema, JsonValue value) {
        var definitions = ResponsesDefinitions.of(schema);
        if (definitions == null) return false;
        var pending = new ArrayDeque<Check>();
        pending.push(new Check(schema, value));
        while (!pending.isEmpty()) {
            var current = pending.pop();
            if (!node(current.schema(), current.value(), definitions, pending)) return false;
        }
        return true;
    }

    private static boolean node(
            JsonObject rule, JsonValue actual, ResponsesDefinitions definitions, ArrayDeque<Check> pending) {
        var type = member(rule, "type");
        if (type != null
                && !(type instanceof JsonString spelling && ResponsesSchema.hasType(spelling.value(), actual))) {
            return false;
        }
        var constant = member(rule, "const");
        if (constant != null && !ResponsesSchema.equalScalar(constant, actual)) {
            return false;
        }
        var options = member(rule, "enum");
        if (options != null
                && !(options instanceof JsonArray list
                        && list.elements().stream().anyMatch(option -> ResponsesSchema.equalScalar(option, actual)))) {
            return false;
        }
        var reference = member(rule, "$ref");
        if (reference != null) {
            var target = reference instanceof JsonString text ? definitions.resolve(text.value()) : null;
            if (target == null) return false;
            pending.push(new Check(target, actual));
        }
        for (var key : CHOICE_KEYWORDS) {
            var alternatives = member(rule, key);
            if (alternatives == null) continue;
            var choice = ResponsesChoices.of(alternatives);
            var branch = choice == null ? null : choice.select(actual);
            if (branch == null) return false;
            pending.push(new Check(branch, actual));
        }
        if (actual instanceof JsonObject object) return members(rule, object, pending);
        if (actual instanceof JsonArray array) return elements(rule, array, pending);
        if (actual instanceof JsonString text) return text(rule, text.value());
        return !(actual instanceof JsonNumber number) || within(rule, "minimum", "maximum", decimal(number));
    }

    private static boolean members(JsonObject rule, JsonObject actual, ArrayDeque<Check> pending) {
        var declared = new HashMap<String, JsonValue>();
        if (member(rule, "properties") instanceof JsonObject properties) {
            for (var property : properties.members()) {
                declared.putIfAbsent(property.name(), property.value());
            }
        }
        var present = new HashSet<String>();
        for (var field : actual.members()) {
            present.add(field.name());
        }
        if (member(rule, "required") instanceof JsonArray required) {
            for (var name : required.elements()) {
                if (!(name instanceof JsonString text) || !present.contains(text.value())) return false;
            }
        }
        boolean closed = member(rule, "additionalProperties") == JsonBoolean.FALSE;
        for (var field : actual.members()) {
            if (declared.get(field.name()) instanceof JsonObject child) {
                pending.push(new Check(child, field.value()));
            } else if (closed) {
                return false;
            }
        }
        return true;
    }

    private static boolean elements(JsonObject rule, JsonArray actual, ArrayDeque<Check> pending) {
        if (!within(
                rule,
                "minItems",
                "maxItems",
                BigDecimal.valueOf(actual.elements().size()))) return false;
        if (member(rule, "items") instanceof JsonObject child) {
            actual.elements().forEach(item -> pending.push(new Check(child, item)));
        }
        return true;
    }

    private static boolean text(JsonObject rule, String actual) {
        var length = BigDecimal.valueOf(actual.codePointCount(0, actual.length()));
        if (!within(rule, "minLength", "maxLength", length)) return false;
        var format = member(rule, "format");
        return format == null || format instanceof JsonString spelling && formatted(spelling.value(), actual);
    }

    private static boolean within(JsonObject rule, String lower, String upper, BigDecimal size) {
        return bound(member(rule, lower), size, 1) && bound(member(rule, upper), size, -1);
    }

    private static boolean bound(@Nullable JsonValue limit, BigDecimal size, int direction) {
        return limit == null || limit instanceof JsonNumber number && size.compareTo(decimal(number)) * direction >= 0;
    }

    private static boolean formatted(String spelling, String text) {
        var format = Format.BY_SPELLING.get(spelling);
        if (format == null) return true;
        try {
            format.parse(text);
            return true;
        } catch (DateTimeParseException malformed) {
            return false;
        }
    }

    private static BigDecimal decimal(JsonNumber number) {
        return new BigDecimal(number.literal());
    }
}
