package org.libprunus.json.type;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;
import org.libprunus.json.type.TypePlan.Kind;
import org.libprunus.json.type.TypePlan.Pointer;
import org.libprunus.json.type.TypePlan.Segment;
import org.libprunus.json.type.TypePlan.Selection;
import org.libprunus.json.type.TypePlan.Shape;
import org.libprunus.json.type.TypePlan.TypedValue;

final class ValuePaths {
    private record Position(Shape shape, JsonValue value, Pointer location, boolean element) {}

    private final TypePlan plan;
    private final List<Segment> path;
    private final List<Selection> selected = new ArrayList<>();

    private ValuePaths(TypePlan plan, List<Segment> path) {
        this.plan = plan;
        this.path = List.copyOf(path);
    }

    static List<Selection> select(TypedValue value, List<Segment> path) {
        var request = new ValuePaths(value.plan(), path);
        request.visit(new Position(value.plan().root(), value.value(), Pointer.root(), false), 0);
        return List.copyOf(request.selected);
    }

    private static Shape selectedBranch(Shape shape, String tag) {
        return Objects.requireNonNull(shape.variants().get(tag), "A validated variant must select a declared branch");
    }

    private void visit(Position position, int depth) {
        var location = position.location;
        if (depth == path.size()) {
            selected.add(new Selection.Present(location, position.value));
            return;
        }
        var shape = position.shape;
        var segment = path.get(depth);
        if (!position.element && shape.many() > 0) {
            var array = ((JsonArray) position.value).elements();
            switch (segment) {
                case Segment.Wildcard ignored -> {
                    for (int i = 0; i < array.size(); i++)
                        visit(new Position(shape, array.get(i), location.index(i), true), depth + 1);
                }
                case Segment.Index item -> {
                    int index = item.index();
                    if (index < 0 || index >= array.size()) unreachable(location.index(index));
                    else visit(new Position(shape, array.get(index), location.index(index), true), depth + 1);
                }
                case Segment.Field ignored -> unreachable(location);
                case Segment.Branch ignored -> unreachable(location);
            }
            return;
        }
        if (shape.kind() == Kind.REF) {
            visit(new Position(plan.named(shape.text("ref", "")), position.value, location, false), depth);
            return;
        }
        if (shape.kind() == Kind.VARIANT) {
            var object = (JsonObject) position.value;
            var tag = shape.text("tag", "variant");
            var actual = ((JsonString) TypePlan.member(object, tag).orElseThrow()).value();
            if (!(segment instanceof Segment.Branch branch) || !branch.name().equals(actual)) {
                var required = segment instanceof Segment.Branch choice
                        ? Optional.of(choice.name())
                        : Optional.<String>empty();
                selected.add(new Selection.Unreachable(location.child(tag), required, Optional.of(actual)));
                return;
            }
            boolean tagged = shape.attributes().containsKey("tag");
            var body = tagged ? object : TypePlan.member(object, "fields").orElseThrow();
            visit(
                    new Position(
                            selectedBranch(shape, actual), body, tagged ? location : location.child("fields"), false),
                    depth + 1);
            return;
        }
        if (!(segment instanceof Segment.Field field) || shape.kind() != Kind.OBJECT) {
            unreachable(location);
            return;
        }
        var child = shape.fields().get(field.name());
        var site = location.child(field.name());
        if (child == null) {
            unreachable(site);
            return;
        }
        var value = TypePlan.member((JsonObject) position.value, field.name());
        if (value.isEmpty()) selected.add(new Selection.Absent(site));
        else visit(new Position(child, value.get(), site, false), depth + 1);
    }

    private void unreachable(Pointer location) {
        selected.add(new Selection.Unreachable(location, Optional.empty(), Optional.empty()));
    }

    static boolean same(TypedValue left, TypedValue right) {
        return same(left.plan(), left.plan().root(), left.value(), right.value(), false)
                && same(right.plan(), right.plan().root(), right.value(), left.value(), false);
    }

    private static boolean same(TypePlan plan, Shape shape, JsonValue left, JsonValue right, boolean element) {
        if (left == right) return true;
        if (!element && shape.many() > 0) {
            if (!(right instanceof JsonArray other)) return false;
            var items = ((JsonArray) left).elements();
            if (items.size() != other.elements().size()) return false;
            for (int i = 0; i < items.size(); i++)
                if (!same(plan, shape, items.get(i), other.elements().get(i), true)) return false;
            return true;
        }
        return switch (shape.kind()) {
            case REF -> same(plan, plan.named(shape.text("ref", "")), left, right, false);
            case DECIMAL ->
                right instanceof JsonString text
                        && TextRules.decimal(text.value())
                        && new BigDecimal(((JsonString) left).value()).compareTo(new BigDecimal(text.value())) == 0;
            case MOMENT ->
                right instanceof JsonString text
                        && TextRules.moment(text.value())
                        && OffsetDateTime.parse(((JsonString) left).value())
                                .isEqual(OffsetDateTime.parse(text.value()));
            case VARIANT -> {
                if (!(right instanceof JsonObject other)) yield false;
                var tag = shape.text("tag", "variant");
                var label = (JsonString) TypePlan.member((JsonObject) left, tag).orElseThrow();
                if (!TypePlan.member(other, tag).filter(label::equals).isPresent()) yield false;
                var branch = selectedBranch(shape, label.value());
                if (shape.attributes().containsKey("tag")) yield same(plan, branch, left, right, false);
                var fields = TypePlan.member(other, "fields");
                yield fields.isPresent()
                        && same(
                                plan,
                                branch,
                                TypePlan.member((JsonObject) left, "fields").orElseThrow(),
                                fields.get(),
                                false);
            }
            case OBJECT -> {
                if (!(right instanceof JsonObject other)) yield false;
                var object = (JsonObject) left;
                if (object.members().size() != other.members().size()) yield false;
                var index = members(other);
                boolean equal = true;
                for (var member : object.members()) {
                    var twin = index.get(member.name());
                    var child = shape.fields().get(member.name());
                    if (twin == null
                            || !(child == null
                                    ? sameWriting(member.value(), twin)
                                    : same(plan, child, member.value(), twin, false))) {
                        equal = false;
                        break;
                    }
                }
                yield equal;
            }
            case INTEGER, ANY -> CanonicalValues.instance(left).equals(CanonicalValues.instance(right));
            case BOOLEAN, CHOICE, DATE, TEXT, FILE -> sameWriting(left, right);
        };
    }

    private static Map<String, JsonValue> members(JsonObject object) {
        var result = new HashMap<String, JsonValue>();
        for (var member : object.members()) result.put(member.name(), member.value());
        return result;
    }

    static boolean sameWriting(JsonValue left, JsonValue right) {
        if (left == right) return true;
        if (left instanceof JsonObject first && right instanceof JsonObject second) {
            if (first.members().size() != second.members().size()) return false;
            var index = members(second);
            for (var member : first.members()) {
                var other = index.get(member.name());
                if (other == null || !sameWriting(member.value(), other)) return false;
            }
            return true;
        }
        if (left instanceof JsonArray first && right instanceof JsonArray second) {
            if (first.elements().size() != second.elements().size()) return false;
            for (int i = 0; i < first.elements().size(); i++)
                if (!sameWriting(first.elements().get(i), second.elements().get(i))) return false;
            return true;
        }
        return left.equals(right);
    }
}
