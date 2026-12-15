package org.libprunus.ai.openai.responses;

import static org.libprunus.ai.openai.responses.ResponsesJson.field;
import static org.libprunus.ai.openai.responses.ResponsesJson.member;
import static org.libprunus.ai.openai.responses.ResponsesJson.text;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.schema.Strictness;
import org.libprunus.ai.schema.ToolSchemaProjection;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonLimits;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonOutput;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;
import org.libprunus.json.JsonWriteResult;
import org.libprunus.json.JsonWriter;

final class ResponsesFunctionSchema {
    private static final Set<String> CHOICE_MEMBERS = Set.of("oneOf", "anyOf", "description", "title");
    private final int budget;
    private final int depthLimit = new JsonLimits().maxContainerDepth();
    private int remaining;
    private boolean failed;
    private boolean unconstrained;

    private ResponsesFunctionSchema(int budget) {
        this.budget = budget;
        remaining = budget;
    }

    // An untranslatable schema is returned unchanged so that ResponsesSchema.checkTool refuses it.
    static ToolSchemaProjection project(JsonValue schema, Strictness requested, int budget) {
        var projection = new ResponsesFunctionSchema(budget);
        var result = projection.node(schema, 0);
        if (projection.failed) return new ToolSchemaProjection(schema, requested, List.of());
        return new ToolSchemaProjection(result, projection.unconstrained ? Strictness.RELAXED : requested, List.of());
    }

    private JsonValue node(JsonValue value, int depth) {
        if (failed) return value;
        if (!(value instanceof JsonObject object) || depth > depthLimit || --remaining < 0) {
            failed = true;
            return value;
        }
        var members = new ArrayList<JsonMember>(object.members().size() + 2);
        var description = "";
        @Nullable JsonValue alternatives = null;
        int choices = 0;
        boolean constrained = false;
        for (var member : object.members()) {
            var argument = member.value();
            switch (ResponsesSchema.Keyword.of(member.name())) {
                case DESCRIPTION -> {
                    if (argument instanceof JsonString text) {
                        description = text.value();
                    } else {
                        failed = true;
                    }
                }
                case PROPERTIES -> members.add(new JsonMember(member.name(), entries(argument, depth)));
                case DEFS -> members.add(depth == 0 ? new JsonMember(member.name(), entries(argument, depth)) : member);
                case ITEMS -> members.add(new JsonMember(member.name(), node(argument, depth + 1)));
                case ONE_OF, ANY_OF -> {
                    constrained = true;
                    choices++;
                    alternatives = argument;
                }
                case TYPE, REF, CONST, ENUM -> {
                    constrained = true;
                    members.add(member);
                }
                case MINIMUM, MAXIMUM, MIN_LENGTH, MAX_LENGTH, MIN_ITEMS, MAX_ITEMS, FORMAT -> {}
                case REQUIRED, ADDITIONAL_PROPERTIES, TITLE, UNKNOWN -> members.add(member);
            }
        }
        var notes = limits(object);
        var added = typing(object);
        if (added != null) members.add(0, field("type", added));
        if (choices > 0) choice(object, alternatives, choices, depth, members, notes);
        unconstrained |= !constrained && !failed;
        var summary = describe(description, notes);
        if (!summary.isEmpty()) members.add(field("description", summary));
        return new JsonObject(members);
    }

    private JsonValue entries(JsonValue value, int depth) {
        if (!(value instanceof JsonObject object)) {
            failed = true;
            return value;
        }
        var translated = new ArrayList<JsonMember>(object.members().size());
        for (var entry : object.members()) {
            translated.add(new JsonMember(entry.name(), node(entry.value(), depth + 1)));
        }
        return new JsonObject(translated);
    }

    private void choice(
            JsonObject object,
            @Nullable JsonValue alternatives,
            int choices,
            int depth,
            List<JsonMember> members,
            List<JsonMember> notes) {
        var choice = ResponsesChoices.of(alternatives);
        if (choices > 1
                || choice == null
                || object.members().stream().anyMatch(entry -> !CHOICE_MEMBERS.contains(entry.name()))) {
            failed = true;
            return;
        }
        if (choice instanceof ResponsesChoices.Constants constants) {
            var labels = new ArrayList<JsonValue>();
            var described = new ArrayList<JsonMember>();
            constants.alternatives().forEach((label, alternative) -> {
                labels.add(new JsonString(label));
                if (member(alternative, "description") instanceof JsonString note) {
                    described.add(new JsonMember(label, note));
                }
            });
            members.add(field("type", "string"));
            members.add(new JsonMember("enum", new JsonArray(labels)));
            if (!described.isEmpty()) notes.add(new JsonMember("options", new JsonObject(described)));
        } else if (choice instanceof ResponsesChoices.Tagged tagged) {
            var branches = new ArrayList<JsonValue>();
            for (var branch : tagged.branches().values()) {
                branches.add(node(branch, depth + 1));
            }
            members.add(new JsonMember("anyOf", new JsonArray(branches)));
        }
    }

    private List<JsonMember> limits(JsonObject object) {
        var notes = new ArrayList<JsonMember>();
        for (var entry : object.members()) {
            var keyword = ResponsesSchema.Keyword.of(entry.name());
            if (!keyword.limit()) continue;
            boolean valid = keyword == ResponsesSchema.Keyword.FORMAT
                    ? entry.value() instanceof JsonString
                    : entry.value() instanceof JsonNumber;
            if (!valid) failed = true;
            notes.add(entry);
        }
        notes.sort((left, right) -> Integer.compare(
                ResponsesSchema.Keyword.of(left.name()).ordinal(),
                ResponsesSchema.Keyword.of(right.name()).ordinal()));
        return notes;
    }

    private @Nullable String typing(JsonObject object) {
        var values = new ArrayList<JsonValue>();
        var constant = member(object, "const");
        if (constant != null) values.add(constant);
        var options = member(object, "enum");
        if (options instanceof JsonArray list && !list.elements().isEmpty()) {
            values.addAll(list.elements());
        } else if (options != null) {
            failed = true;
        }
        if (values.isEmpty()) return null;
        var declared = member(object, "type");
        if (declared != null && !(declared instanceof JsonString)) {
            failed = true;
            return null;
        }
        var type = declared instanceof JsonString text ? text.value() : ResponsesSchema.scalarType(values.get(0));
        for (var value : values) {
            if (type == null || ResponsesSchema.scalarType(value) == null || !ResponsesSchema.hasType(type, value)) {
                failed = true;
                return null;
            }
        }
        return declared == null ? type : null;
    }

    private String describe(String description, List<JsonMember> notes) {
        if (notes.isEmpty() || failed) return description;
        if (!(JsonWriter.canonical(new JsonObject(notes), budget, JsonOutput.bytes(budget))
                instanceof JsonWriteResult.Written written)) {
            failed = true;
            return description;
        }
        return (description.isEmpty() ? "" : description + "\n")
                + ResponsesTypedSchema.DESCRIPTION_VERSION
                + text(written.utf8());
    }
}
