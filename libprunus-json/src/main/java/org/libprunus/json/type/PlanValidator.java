package org.libprunus.json.type;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonBoolean;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonNull;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;
import org.libprunus.json.type.TypePlan.AtDomain;
import org.libprunus.json.type.TypePlan.EmptyPolicy;
import org.libprunus.json.type.TypePlan.Foreign;
import org.libprunus.json.type.TypePlan.Input;
import org.libprunus.json.type.TypePlan.Issue;
import org.libprunus.json.type.TypePlan.Kind;
import org.libprunus.json.type.TypePlan.Occurrence;
import org.libprunus.json.type.TypePlan.Pointer;
import org.libprunus.json.type.TypePlan.Problems;
import org.libprunus.json.type.TypePlan.Rejected;
import org.libprunus.json.type.TypePlan.Rule;
import org.libprunus.json.type.TypePlan.Segment;
import org.libprunus.json.type.TypePlan.Shape;
import org.libprunus.json.type.TypePlan.Site;
import org.libprunus.json.type.TypePlan.TypedValue;
import org.libprunus.json.type.TypePlan.Valid;
import org.libprunus.json.type.TypePlan.ValueReading;

final class PlanValidator {
    private static final String DEFAULT_TAG = "variant";
    private static final String VARIANT_FIELDS = "fields";

    @FunctionalInterface
    interface Instruction {
        Pair read(PlanValidator validator, Shape shape, JsonValue value, Pointer pointer);
    }

    private record Pair(JsonValue value, JsonValue canonical) {
        Pair(JsonValue value) {
            this(value, value);
        }
    }

    private final TypePlan plan;
    private final Input input;
    private final List<Issue> issues = new ArrayList<>();
    private final List<Foreign> foreign = new ArrayList<>();
    private final List<Segment> path = new ArrayList<>();
    private final Set<Shape> defaults = new HashSet<>();
    private int visited;

    PlanValidator(TypePlan plan, Input input) {
        this.plan = plan;
        this.input = input;
    }

    static Instruction link(Kind kind) {
        return switch (kind) {
            case ANY -> (validator, shape, value, pointer) -> new Pair(value);
            case REF ->
                (validator, shape, value, pointer) ->
                        validator.read(validator.plan.named(shape.text("ref", "")), value, pointer);
            case OBJECT ->
                (validator, shape, value, pointer) -> validator.object(shape, value, pointer, Optional.empty());
            case VARIANT -> PlanValidator::variant;
            case TEXT -> PlanValidator::text;
            case INTEGER -> PlanValidator::integer;
            case BOOLEAN ->
                (validator, shape, value, pointer) ->
                        value instanceof JsonBoolean ? new Pair(value) : validator.error(Rule.TYPE, pointer, value);
            case FILE -> PlanValidator::file;
            case CHOICE -> PlanValidator::choice;
            case DECIMAL ->
                (validator, shape, value, pointer) ->
                        validator.format(value, pointer, Rule.DECIMAL, TextRules::decimal);
            case DATE ->
                (validator, shape, value, pointer) -> validator.format(value, pointer, Rule.DATE, TextRules::date);
            case MOMENT ->
                (validator, shape, value, pointer) -> validator.format(value, pointer, Rule.MOMENT, TextRules::moment);
        };
    }

    ValueReading validate(Shape root) {
        Pair result = read(root, input.tree(), input.options().prefix());
        if (!issues.isEmpty()) return new Rejected(Problems.of(issues));
        return new Valid(new TypedValue(plan, result.value, result.canonical, foreign));
    }

    private Site site(Pointer pointer) {
        return new Site(Optional.of(pointer), input.site(pointer).position(), path);
    }

    private void issue(Rule rule, Pointer pointer) {
        issues.add(new Issue(rule, site(pointer), Optional.empty(), Map.of()));
    }

    private void missing(Pointer pointer, String name) {
        issues.add(new Issue(Rule.MISSING, site(pointer), Optional.of(name), Map.of()));
    }

    private Pair error(Rule rule, Pointer pointer, JsonValue value) {
        issue(rule, pointer);
        return new Pair(value);
    }

    private Pair read(Shape shape, JsonValue value, Pointer pointer) {
        if (shape.many > 0) return array(shape, value, pointer);
        return single(shape, value, pointer);
    }

    private Pair single(Shape shape, JsonValue value, Pointer pointer) {
        if (shape.kind != Kind.REF && ++visited > input.options().budget().items())
            return error(Rule.ITEMS, pointer, value);
        int previous = issues.size();
        Pair pair = shape.instruction.read(this, shape, value, pointer);
        if (previous == issues.size()
                && shape.kind == Kind.FILE
                && input.options().fileDomain().isPresent()) {
            var file = input.options()
                    .fileDomain()
                    .get()
                    .validate(pair.value, new AtDomain(plan, shape), new Occurrence(pointer, site(pointer)));
            if (file instanceof Rejected rejected)
                issues.addAll(rejected.problems().details());
        }
        if (previous == issues.size() && shape.attributes.get("domain") instanceof JsonString key) {
            if (!plan.registered(key.value())) return error(Rule.REGISTRATION, pointer, value);
            var reading = plan.domain(key.value())
                    .validate(pair.value, new AtDomain(plan, shape), new Occurrence(pointer, site(pointer)));
            if (reading instanceof Rejected rejected)
                issues.addAll(rejected.problems().details());
            else foreign.add(new Foreign(key.value(), pointer));
        }
        return pair;
    }

    private boolean usesNestedFields(Shape shape) {
        while (shape.kind == Kind.REF) {
            shape = plan.named(shape.text("ref", ""));
            if (shape.many > 0) return false;
        }
        return shape.kind == Kind.VARIANT && !shape.attributes.containsKey("tag");
    }

    private void duplicateNestedMember(JsonObject item, Pointer location, String name) {
        var label = (JsonString) TypePlan.member(item, DEFAULT_TAG).orElseThrow();
        var body = (JsonObject) TypePlan.member(item, VARIANT_FIELDS).orElseThrow();
        var owner = location.child(VARIANT_FIELDS);
        path.add(new Segment.Branch(label.value()));
        path.add(new Segment.Field(name));
        issue(Rule.UNIQUE, TypePlan.member(body, name).isPresent() ? owner.child(name) : owner);
        path.removeLast();
        path.removeLast();
    }

    private Pair array(Shape shape, JsonValue value, Pointer pointer) {
        if (!(value instanceof JsonArray array)) return error(Rule.TYPE, pointer, value);
        var items = array.elements();
        if (items.size() > shape.many || !shape.optional && items.isEmpty()) return error(Rule.ITEMS, pointer, value);
        var values = new ArrayList<JsonValue>(items.size());
        var canonical = new ArrayList<JsonValue>(items.size());
        var unique = shape.attributes.get("unique");
        boolean nested = unique instanceof JsonString && !items.isEmpty() && usesNestedFields(shape);
        var seen = new HashSet<Object>();
        int last = -1;
        for (int i = 0; i < items.size(); i++) {
            var location = pointer.index(i);
            var item = items.get(i);
            path.add(new Segment.Index(i));
            int start = issues.size();
            var pair = item instanceof JsonNull ? error(Rule.TYPE, location, item) : single(shape, item, location);
            if (start == issues.size()) {
                if (unique == JsonBoolean.TRUE && !seen.add(CanonicalValues.instance(item)))
                    issue(Rule.UNIQUE, location);
                if (unique instanceof JsonString key && pair.value instanceof JsonObject object) {
                    if (nested) {
                        var body = (JsonObject)
                                TypePlan.member(object, VARIANT_FIELDS).orElseThrow();
                        var member = TypePlan.member(body, key.value()).orElseThrow();
                        if (!seen.add(CanonicalValues.instance(member)))
                            duplicateNestedMember((JsonObject) item, location, key.value());
                    } else {
                        var keyValue = TypePlan.member(object, key.value());
                        if (keyValue.isPresent() && !seen.add(CanonicalValues.instance(keyValue.get())))
                            issue(Rule.UNIQUE, location.child(key.value()));
                    }
                }
                if (shape.kind == Kind.CHOICE && unique != JsonBoolean.TRUE) {
                    int index = item instanceof JsonString text
                            ? Objects.requireNonNull(
                                    shape.options.get(text.value()), "A validated choice must have an option index")
                            : shape.options.size();
                    if (index <= last) issue(Rule.CHOICE, location);
                    last = index;
                }
            }
            values.add(pair.value);
            canonical.add(pair.canonical);
            path.removeLast();
        }
        return new Pair(new JsonArray(values), new JsonArray(canonical));
    }

    private Pair object(Shape shape, JsonValue value, Pointer pointer, Optional<String> discriminator) {
        if (!(value instanceof JsonObject object)) return error(Rule.TYPE, pointer, value);
        var values = new ArrayList<JsonMember>();
        var canonical = new ArrayList<JsonMember>();
        var present = new HashSet<String>();
        for (var member : object.members()) {
            String name = member.name();
            if (name.startsWith("@") || discriminator.filter(name::equals).isPresent()) {
                values.add(member);
                canonical.add(member);
                continue;
            }
            var field = shape.fields.get(name);
            var site = pointer.child(name);
            path.add(new Segment.Field(name));
            if (field == null) issue(Rule.UNKNOWN, site);
            else if (!omit(field, member.value())) {
                present.add(name);
                Pair pair = read(field, member.value(), site);
                values.add(new JsonMember(name, pair.value));
                var fallback = field.attributes.get("default");
                if (fallback == null
                        || !CanonicalValues.instance(pair.canonical).equals(CanonicalValues.instance(fallback)))
                    canonical.add(new JsonMember(name, pair.canonical));
            }
            path.removeLast();
        }
        for (var field : shape.required) {
            String name = field.name();
            if (present.contains(name)) continue;
            path.add(new Segment.Field(name));
            var fallback = field.attributes.get("default");
            if (fallback == null) missing(pointer, name);
            else if (!defaults.add(field)) issue(Rule.DEFAULT, field.site.child("default"));
            else {
                var pair = read(field, fallback, pointer.child(name));
                defaults.remove(field);
                values.add(new JsonMember(name, pair.value));
            }
            path.removeLast();
        }
        return new Pair(new JsonObject(values), new JsonObject(canonical));
    }

    private boolean omit(Shape field, JsonValue value) {
        return field.optional
                && input.options().empty() == EmptyPolicy.OMIT_OPTIONAL
                && (field.many > 0
                                && value instanceof JsonArray array
                                && array.elements().isEmpty()
                        || field.kind == Kind.TEXT
                                && value instanceof JsonString text
                                && text.value().isEmpty());
    }

    private Pair variant(Shape shape, JsonValue value, Pointer pointer) {
        if (!(value instanceof JsonObject object)) return error(Rule.TYPE, pointer, value);
        String tag = shape.text("tag", DEFAULT_TAG);
        var selected = TypePlan.member(object, tag);
        if (selected.isEmpty()) {
            missing(pointer, tag);
            return new Pair(value);
        }
        if (!(selected.get() instanceof JsonString label)) return error(Rule.TYPE, pointer.child(tag), value);
        var branch = shape.variants.get(label.value());
        if (branch == null) return error(Rule.VARIANT, pointer.child(tag), value);
        path.add(new Segment.Branch(label.value()));
        Pair result;
        if (!usesNestedFields(shape)) result = object(branch, object, pointer, Optional.of(tag));
        else {
            var values = new ArrayList<JsonMember>();
            var canonical = new ArrayList<JsonMember>();
            var entries = TypePlan.member(object, VARIANT_FIELDS);
            if (entries.isEmpty()) missing(pointer, VARIANT_FIELDS);
            for (var entry : object.members()) {
                if (entry.name().equals(VARIANT_FIELDS)) {
                    var pair = object(branch, entry.value(), pointer.child(VARIANT_FIELDS), Optional.empty());
                    values.add(new JsonMember(VARIANT_FIELDS, pair.value));
                    canonical.add(new JsonMember(VARIANT_FIELDS, pair.canonical));
                } else if (entry.name().equals(tag) || entry.name().startsWith("@")) {
                    values.add(entry);
                    canonical.add(entry);
                } else issue(Rule.UNKNOWN, pointer.child(entry.name()));
            }
            result = new Pair(new JsonObject(values), new JsonObject(canonical));
        }
        path.removeLast();
        return result;
    }

    private Pair integer(Shape shape, JsonValue value, Pointer pointer) {
        if (!(value instanceof JsonNumber number) || !TextRules.integer(number.literal()))
            return error(Rule.TYPE, pointer, value);
        var amount = new java.math.BigInteger(number.literal());
        if (shape.attributes.get("min") instanceof JsonNumber low
                        && amount.compareTo(new java.math.BigInteger(low.literal())) < 0
                || shape.attributes.get("max") instanceof JsonNumber high
                        && amount.compareTo(new java.math.BigInteger(high.literal())) > 0) issue(Rule.RANGE, pointer);
        return new Pair(value);
    }

    private Pair text(Shape shape, JsonValue value, Pointer pointer) {
        if (!(value instanceof JsonString text)) return error(Rule.TYPE, pointer, value);
        String content = text.value();
        int length = content.codePointCount(0, content.length());
        if (length > shape.number("max_length", 0) || shape.flag("one_line") && !TextRules.singleLine(content))
            issue(Rule.TEXT, pointer);
        return new Pair(value);
    }

    private Pair format(JsonValue value, Pointer pointer, Rule rule, java.util.function.Predicate<String> check) {
        if (!(value instanceof JsonString text)) return error(Rule.TYPE, pointer, value);
        if (!check.test(text.value())) issue(rule, pointer);
        return new Pair(value);
    }

    private Pair choice(Shape shape, JsonValue value, Pointer pointer) {
        if (value instanceof JsonString option && shape.options.containsKey(option.value())) return new Pair(value);
        if (value instanceof JsonObject object && shape.attributes.containsKey("own_answer")) {
            var answer = TypePlan.member(object, "own_answer");
            if (answer.orElse(JsonNull.NULL) instanceof JsonString text
                    && object.members().size() == 1
                    && text.value().codePointCount(0, text.value().length()) <= shape.number("own_answer", 0))
                return new Pair(value);
        }
        return error(Rule.CHOICE, pointer, value);
    }

    private Pair file(Shape shape, JsonValue value, Pointer pointer) {
        if (!(value instanceof JsonObject object)) return error(Rule.TYPE, pointer, value);
        for (String key : List.of("name", "size", "ref"))
            if (TypePlan.member(object, key).isEmpty()) missing(pointer, key);
        for (var member : object.members()) {
            if (member.name().startsWith("@")) continue;
            var at = pointer.child(member.name());
            switch (member.name()) {
                case "name" -> {
                    if (!(member.value() instanceof JsonString name)) {
                        issue(Rule.TYPE, at);
                        continue;
                    }
                    String text = name.value();
                    int last = text.lastIndexOf('.');
                    var allowed = (JsonArray) Objects.requireNonNull(
                            shape.attributes.get("endings"), "A compiled file type requires an endings array");
                    var suffix = last < 0 ? "" : text.substring(last + 1);
                    if (!TextRules.ending(suffix)
                            || allowed.elements().stream()
                                    .noneMatch(
                                            item -> ((JsonString) item).value().equalsIgnoreCase(suffix))) {
                        var endings = allowed.elements().stream()
                                .map(item -> ((JsonString) item).value())
                                .toList();
                        var detail = new TypePlan.FileEnding(suffix, endings);
                        issues.add(new Issue(Rule.FILE, site(at), Optional.empty(), Map.of(), Optional.of(detail)));
                    } else if (text.codePointCount(0, text.length()) > ShapeBounds.FILE_NAME
                            || !TextRules.singleLine(text)) issue(Rule.FILE, at);
                }
                case "size" -> {
                    if (!(member.value() instanceof JsonNumber size) || !TextRules.integer(size.literal()))
                        issue(Rule.TYPE, at);
                    else {
                        var amount = new java.math.BigInteger(size.literal());
                        if (amount.signum() < 0
                                || amount.compareTo(new java.math.BigInteger(
                                                shape.fileSizeBound().literal()))
                                        > 0) issue(Rule.RANGE, at);
                    }
                }
                case "ref" -> {
                    if (!(member.value() instanceof JsonString ref)
                            || ref.value().codePointCount(0, ref.value().length()) > ShapeBounds.FILE_REFERENCE
                            || !TextRules.singleLine(ref.value())) issue(Rule.FILE, at);
                }
                default -> issue(Rule.UNKNOWN, at);
            }
        }
        return new Pair(value);
    }
}
