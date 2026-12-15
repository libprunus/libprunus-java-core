package org.libprunus.json.type;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonBoolean;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonNull;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;
import org.libprunus.json.type.TypePlan.Budget;
import org.libprunus.json.type.TypePlan.BuildResult;
import org.libprunus.json.type.TypePlan.Built;
import org.libprunus.json.type.TypePlan.Input;
import org.libprunus.json.type.TypePlan.Issue;
import org.libprunus.json.type.TypePlan.Kind;
import org.libprunus.json.type.TypePlan.Pointer;
import org.libprunus.json.type.TypePlan.Problems;
import org.libprunus.json.type.TypePlan.ReadOptions;
import org.libprunus.json.type.TypePlan.Rejected;
import org.libprunus.json.type.TypePlan.Rule;
import org.libprunus.json.type.TypePlan.Shape;
import org.libprunus.json.type.TypePlan.TypeSystem;

final class PlanCompiler {
    record Layout(
            Pointer site,
            Kind kind,
            Map<String, JsonValue> attributes,
            Map<String, Shape> fields,
            Map<String, Shape> variants,
            Map<String, Integer> options) {
        List<Shape> required() {
            return fields.values().stream()
                    .filter(field -> !field.optional || field.attributes.containsKey("default"))
                    .toList();
        }
    }

    record Compiled(Map<String, Shape> shapes, List<String> roots) {}

    private final Map<String, Long> parameters;
    private final List<Issue> issues = new ArrayList<>();
    private final List<Shape> all = new ArrayList<>();
    private final Map<String, Shape> named = new LinkedHashMap<>();
    private final List<String> roots = new ArrayList<>();
    private final Set<String> names = new HashSet<>();
    private static final Set<String> UNIVERSAL =
            Set.of("name", "kind", "optional", "many", "doc", "unique", "default", "domain");

    private PlanCompiler(Map<String, Long> parameters) {
        this.parameters = parameters;
    }

    static JsonObject configuration(String name) {
        return new JsonObject(List.of(
                new JsonMember("name", new JsonString(name)),
                new JsonMember("kind", new JsonString(Kind.ANY.spelling())),
                new JsonMember("domain", new JsonString(name)),
                new JsonMember("optional", JsonBoolean.TRUE)));
    }

    static BuildResult compile(
            PlanAssembly assembly, JsonObject specification, Map<String, Long> parameters, Budget budget) {
        var gate = InputReader.read(specification, ReadOptions.of(budget));
        if (gate instanceof Rejected rejected) return rejected;
        var compiler = new PlanCompiler(parameters);
        compiler.compile(specification);
        if (!compiler.issues.isEmpty()) return new Rejected(Problems.of(compiler.issues));
        var result = new TypeSystem(
                new Compiled(Collections.unmodifiableMap(compiler.named), List.copyOf(compiler.roots)),
                assembly.settings());
        var plan = result.root(compiler.roots.getFirst());
        for (var shape : compiler.all) {
            if (shape.attributes.containsKey("domain") && !plan.registered(shape.text("domain", "")))
                compiler.invalid(shape.site.child("domain"), Rule.REGISTRATION);
            if (shape.attributes.containsKey("default")) {
                var value = shape.attributes.get("default");
                var input = InputReader.read(value, ReadOptions.of(budget));
                if (!shape.optional
                        || !(input instanceof Input checked)
                        || new PlanValidator(plan, checked).validate(shape) instanceof Rejected)
                    compiler.invalid(shape.site.child("default"), Rule.DEFAULT);
            }
        }
        return compiler.issues.isEmpty() ? new Built(result) : new Rejected(Problems.of(compiler.issues));
    }

    private void compile(JsonObject document) {
        Pointer root = Pointer.root();
        var types = array(TypePlan.member(document, "types").orElse(JsonNull.NULL), root.child("types"));
        for (int i = 0; i < types.size(); i++) {
            var site = root.child("types").index(i);
            if (types.get(i) instanceof JsonObject type) {
                Shape shape = shape(type, site);
                if (named.putIfAbsent(shape.name(), shape) != null) invalid(site.child("name"), Rule.UNIQUE);
            } else invalid(site, Rule.TYPE);
        }
        var entries = array(TypePlan.member(document, "roots").orElse(JsonNull.NULL), root.child("roots"));
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i) instanceof JsonString name && named.containsKey(name.value()) && names.add(name.value()))
                roots.add(name.value());
            else invalid(root.child("roots").index(i), Rule.REFERENCE);
        }
        if (roots.isEmpty()) invalid(root.child("roots"), Rule.MISSING);
        for (var shape : all) {
            Shape target = resolve(shape);
            if (target != null && shape.attributes.get("unique") instanceof JsonString member) {
                if (target.kind == Kind.VARIANT) {
                    for (var branch : target.variants.values())
                        if (!guaranteed(branch, member.value())) invalid(shape.site.child("unique"), Rule.DECLARATION);
                } else if (!guaranteed(target, member.value())) invalid(shape.site.child("unique"), Rule.DECLARATION);
            }
        }
    }

    private static boolean guaranteed(Shape shape, String name) {
        Shape field = shape.fields.get(name);
        return field != null && (!field.optional || field.attributes.containsKey("default"));
    }

    private @Nullable Shape resolve(Shape shape) {
        if (shape.kind != Kind.REF) return shape;
        var seen = new HashSet<Shape>();
        Shape current = shape;
        while (current.kind == Kind.REF) {
            if (!seen.add(current)) {
                invalid(current.site.child("ref"), Rule.REFERENCE);
                return null;
            }
            var next = named.get(current.text("ref", ""));
            if (next == null) {
                invalid(current.site.child("ref"), Rule.REFERENCE);
                return null;
            }
            if (next.many > 0) return next;
            current = next;
        }
        return current;
    }

    private Shape shape(JsonObject object, Pointer site) {
        var attributes = new LinkedHashMap<String, JsonValue>();
        for (var member : object.members()) {
            var value = member.value();
            if (value instanceof JsonObject reference
                    && Set.of("max", "many", "max_length", "max_bytes", "own_answer")
                            .contains(member.name())) {
                var parameter = TypePlan.member(reference, "param").orElse(JsonNull.NULL);
                Long amount = parameter instanceof JsonString key ? parameters.get(key.value()) : null;
                if (amount == null || reference.members().size() != 1) {
                    invalid(site.child(member.name()), Rule.PARAMETER);
                    continue;
                }
                value = new JsonNumber(Long.toString(amount));
            }
            attributes.put(member.name(), value);
        }
        String name = string(attributes, "name", site);
        Kind kind = Kind.parse(string(attributes, "kind", site)).orElse(null);
        if (kind == null) {
            invalid(site.child("kind"), Rule.DECLARATION);
            kind = Kind.ANY;
        }
        if (name.isEmpty()) invalid(site.child("name"), Rule.DECLARATION);
        for (var key : attributes.keySet()) {
            if (!key.startsWith("@")
                    && !UNIVERSAL.contains(key)
                    && !allowed(kind).contains(key)) invalid(site.child(key), Rule.UNKNOWN);
        }
        for (var key : List.of("optional", "one_line")) {
            if (attributes.containsKey(key) && !(attributes.get(key) instanceof JsonBoolean))
                invalid(site.child(key), Rule.TYPE);
        }
        for (var key : List.of("many", "max_length", "own_answer", "max_bytes", "min", "max")) {
            if (!(attributes.containsKey(key))) continue;
            if (!(attributes.get(key) instanceof JsonNumber n) || !TextRules.integer(n.literal())) {
                invalid(site.child(key), Rule.TYPE);
                attributes.remove(key);
                continue;
            }
            var amount = new java.math.BigInteger(n.literal());
            boolean range = switch (key) {
                case "min", "max" -> true;
                case "max_length" -> amount.signum() >= 0 && amount.bitLength() <= 31;
                case "max_bytes" -> amount.signum() >= 0 && amount.bitLength() <= 53;
                default -> amount.signum() > 0 && amount.bitLength() <= 31;
            };
            if (!range) {
                invalid(site.child(key), Rule.RANGE);
                attributes.remove(key);
            }
        }
        if (kind == Kind.TEXT && !attributes.containsKey("max_length")) invalid(site, Rule.MISSING);
        if (kind == Kind.INTEGER
                && attributes.get("min") instanceof JsonNumber min
                && attributes.get("max") instanceof JsonNumber max
                && new java.math.BigInteger(min.literal()).compareTo(new java.math.BigInteger(max.literal())) > 0)
            invalid(site.child("max"), Rule.RANGE);
        if (attributes.containsKey("unique")
                && (!attributes.containsKey("many")
                        || !(attributes.get("unique") instanceof JsonString
                                || attributes.get("unique") instanceof JsonBoolean)))
            invalid(site.child("unique"), Rule.DECLARATION);
        var fields = fields(attributes.get("fields"), site.child("fields"));
        var variants = new LinkedHashMap<String, Shape>();
        if (kind == Kind.VARIANT) {
            var tag = attributes.get("tag") instanceof JsonString text ? text.value() : "variant";
            var entries = array(attributes.get("variants"), site.child("variants"));
            if (entries.isEmpty()) invalid(site.child("variants"), Rule.MISSING);
            for (int i = 0; i < entries.size(); i++) {
                var location = site.child("variants").index(i);
                if (!(entries.get(i) instanceof JsonObject branch)) {
                    invalid(location, Rule.TYPE);
                    continue;
                }
                var branchAttributes = new LinkedHashMap<String, JsonValue>();
                for (var entry : branch.members()) branchAttributes.put(entry.name(), entry.value());
                String label = string(branchAttributes, "name", location);
                var slots = new LinkedHashMap<>(fields);
                for (var slot : fields(branchAttributes.get("fields"), location.child("fields"))
                        .values()) {
                    if (slots.putIfAbsent(slot.name(), slot) != null) invalid(slot.site.child("name"), Rule.UNIQUE);
                }
                if (attributes.containsKey("tag") && slots.containsKey(tag))
                    invalid(slots.get(tag).site.child("name"), Rule.UNIQUE);
                var layout = new Layout(
                        location,
                        Kind.OBJECT,
                        Map.copyOf(branchAttributes),
                        Collections.unmodifiableMap(slots),
                        Map.of(),
                        Map.of());
                if (variants.putIfAbsent(label, new Shape(layout)) != null)
                    invalid(location.child("name"), Rule.UNIQUE);
            }
        }
        var options = new LinkedHashMap<String, Integer>();
        if (kind == Kind.CHOICE) {
            var entries = array(attributes.get("options"), site.child("options"));
            if (entries.isEmpty()) invalid(site.child("options"), Rule.MISSING);
            for (int i = 0; i < entries.size(); i++) {
                var option = site.child("options").index(i).child("option");
                if (entries.get(i) instanceof JsonObject entry
                        && TypePlan.member(entry, "option").orElse(JsonNull.NULL) instanceof JsonString label) {
                    if (!TextRules.visible(label.value())) invalid(option, Rule.TEXT);
                    if (options.putIfAbsent(label.value(), i) != null) invalid(option, Rule.UNIQUE);
                } else invalid(option, Rule.TYPE);
            }
        }
        if (kind == Kind.FILE) {
            if (!attributes.containsKey("max_bytes")) invalid(site, Rule.MISSING);
            var endings = array(attributes.get("endings"), site.child("endings"));
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < endings.size(); i++)
                if (!(endings.get(i) instanceof JsonString suffix)
                        || !TextRules.ending(suffix.value())
                        || !seen.add(suffix.value().toLowerCase(Locale.ROOT)))
                    invalid(site.child("endings").index(i), Rule.FILE);
        }
        var layout = new Layout(
                site,
                kind,
                Collections.unmodifiableMap(attributes),
                fields,
                Collections.unmodifiableMap(variants),
                Collections.unmodifiableMap(options));
        var shape = new Shape(layout);
        all.add(shape);
        return shape;
    }

    private Map<String, Shape> fields(@Nullable JsonValue value, Pointer pointer) {
        if (value == null) return Map.of();
        var entries = array(value, pointer);
        var result = new LinkedHashMap<String, Shape>();
        for (int i = 0; i < entries.size(); i++) {
            var at = pointer.index(i);
            if (!(entries.get(i) instanceof JsonObject field)) {
                invalid(at, Rule.TYPE);
                continue;
            }
            Shape shape = shape(field, at);
            if (shape.name().startsWith("@") || shape.name().contains(".")) invalid(at.child("name"), Rule.DECLARATION);
            if (result.putIfAbsent(shape.name(), shape) != null) invalid(at.child("name"), Rule.UNIQUE);
        }
        return Collections.unmodifiableMap(result);
    }

    private static Set<String> allowed(Kind kind) {
        return switch (kind) {
            case REF -> Set.of("ref");
            case OBJECT -> Set.of("fields");
            case VARIANT -> Set.of("fields", "variants", "tag");
            case INTEGER -> Set.of("min", "max");
            case TEXT -> Set.of("max_length", "one_line");
            case CHOICE -> Set.of("options", "own_answer");
            case FILE -> Set.of("endings", "max_bytes");
            case DECIMAL, DATE, MOMENT, BOOLEAN, ANY -> Set.of();
        };
    }

    private String string(Map<String, JsonValue> attributes, String name, Pointer site) {
        if (attributes.get(name) instanceof JsonString text) return text.value();
        invalid(site.child(name), Rule.MISSING);
        return "";
    }

    private List<JsonValue> array(@Nullable JsonValue value, Pointer site) {
        if (value instanceof JsonArray array) return array.elements();
        invalid(site, Rule.TYPE);
        return List.of();
    }

    private void invalid(Pointer site, Rule rule) {
        issues.add(Issue.at(rule, site));
    }
}
