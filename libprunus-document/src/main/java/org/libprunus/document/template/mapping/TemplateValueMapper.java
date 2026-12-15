package org.libprunus.document.template.mapping;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.DocumentRefusal;
import org.libprunus.document.rendering.RenderIntent;
import org.libprunus.document.rendering.RenderKind;
import org.libprunus.document.rendering.RenderResolution;
import org.libprunus.document.rendering.Renderings;
import org.libprunus.document.rendering.ScalarKind;
import org.libprunus.document.rendering.ScalarText;
import org.libprunus.document.template.TemplateContract;
import org.libprunus.document.template.TemplateValue;
import org.libprunus.document.template.TemplateValueMismatch;
import org.libprunus.document.template.TemplateValues;
import org.libprunus.document.template.syntax.TemplateField;
import org.libprunus.document.template.syntax.TemplateValueMatching;
import org.libprunus.document.template.syntax.ValuePosition;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonBoolean;
import org.libprunus.json.JsonMember;
import org.libprunus.json.JsonNull;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;

public final class TemplateValueMapper {
    private enum Scope {
        STRICT,
        LAYOUT
    }

    private final ValueTree tree;
    private final Scope scope;
    private final Map<ValuePosition, PositionFact> facts = new LinkedHashMap<>();
    private final Map<ValuePosition, RenderIntent> intents = new LinkedHashMap<>();
    private final Set<ValuePosition> usedFacts = new HashSet<>();
    private final Set<ValuePosition> usedIntents = new HashSet<>();
    private final Set<ValuePosition> omitted = new HashSet<>();
    private final Map<ValuePosition, ValuePosition> governing = new HashMap<>();
    private final TemplateValueMatching.Issues issues = new TemplateValueMatching.Issues();
    private long characters;

    private TemplateValueMapper(ValueTree tree, Scope scope) {
        this.tree = tree;
        this.scope = scope;
    }

    public static List<TemplateField> fields(TemplateContract.FieldDeclaration declaration) {
        return declaration.fields().stream()
                .<TemplateField>map(field -> switch (field) {
                    case TemplateContract.Field.Scalar scalar -> new TemplateField.Text(scalar.name());
                    case TemplateContract.Field.ScalarList list -> new TemplateField.ScalarList(list.name());
                    case TemplateContract.Field.Conditional condition ->
                        new TemplateField.Part(
                                condition.name(),
                                condition.members().stream()
                                        .map(TemplateField.Text::new)
                                        .toList());
                    case TemplateContract.Field.Part part ->
                        new TemplateField.Part(
                                part.name(),
                                part.members().stream()
                                        .map(TemplateField.Text::new)
                                        .toList());
                })
                .toList();
    }

    public static ValueTree projection(TemplateContract.Projection input) {
        var limits = MappingLimits.builder()
                .maximumSingleValueCharacters(input.budgets().valueCharacters())
                .maximumTotalCharacters(input.budgets().totalValueCharacters())
                .build();
        JsonObject root = input.values();
        if (!input.defaults().members().isEmpty()) {
            var supplied = new HashSet<String>();
            for (var member : root.members()) supplied.add(member.name());
            var members = new ArrayList<>(root.members());
            for (var member : input.defaults().members()) {
                if (!supplied.contains(member.name())) members.add(member);
            }
            root = new JsonObject(members);
        }
        return ValueTree.builder(root)
                .limits(limits)
                .presentation(input.presentation())
                .facts(input.facts().stream().map(PositionFact::internal).toList())
                .intents(input.intents().stream()
                        .map(intent -> new PositionIntent(PositionFact.internal(intent.position()), intent.intent()))
                        .toList())
                .build();
    }

    public static TemplateValueMapping map(ValueTree tree, List<TemplateField> fields) {
        return new TemplateValueMapper(tree, Scope.STRICT).apply(fields);
    }

    public static TemplateValueMapping layout(ValueTree tree, List<TemplateField> fields) {
        return new TemplateValueMapper(tree, Scope.LAYOUT).apply(fields);
    }

    private TemplateValueMapping apply(List<TemplateField> fields) {
        var root = ValuePosition.ROOT;
        structural();
        if (tree.overflow != null) refuse(TemplateValueMismatch.STRUCTURAL_LIMIT, tree.overflow);
        var failure = issues.failure();
        if (failure.isPresent()) return rejected(failure.get());

        Set<ValuePosition> repeatedFacts = new HashSet<>();
        for (PositionFact fact : tree.facts) {
            if (facts.putIfAbsent(fact.position(), fact) != null) repeatedFacts.add(fact.position());
        }
        Set<ValuePosition> repeatedIntents = new HashSet<>();
        for (PositionIntent intent : tree.intents) {
            if (intents.putIfAbsent(intent.position(), intent.intent()) != null) repeatedIntents.add(intent.position());
        }
        if (tree.root instanceof JsonObject object) extraMembers(object, fields, root);
        TemplateValues values = tree.root instanceof JsonObject object ? object(object, fields, root) : null;
        if (values == null) shape(tree.root, root);
        for (var fact : tree.facts) {
            var at = fact.position();
            if (repeatedFacts.contains(at) || !usedFacts.contains(at) && !inOmittedProjection(at)) {
                refuse(TemplateValueMismatch.INVALID_POSITION_FACT, at);
            }
        }
        for (var intent : tree.intents) {
            var at = intent.position();
            if (repeatedIntents.contains(at) || !usedIntents.contains(at) && !inOmittedProjection(at)) {
                refuse(TemplateValueMismatch.INVALID_INTENT, at);
            }
        }
        failure = issues.failure();
        if (failure.isPresent()) return rejected(failure.get());
        return new TemplateValueMapping.Mapped(java.util.Objects.requireNonNull(values), governing);
    }

    private boolean inOmittedProjection(ValuePosition position) {
        if (scope != Scope.LAYOUT) return false;
        var path = ValuePosition.ROOT;
        boolean unselected = false;
        JsonValue current = tree.root;
        for (var component : position.components()) {
            if (facts.get(path) instanceof PositionFact.Hidden) return false;
            switch (component) {
                case ValuePosition.Component.Member member -> {
                    if (!(current instanceof JsonObject object)) return false;
                    JsonValue child = members(object).get(member.name());
                    if (child == null) return false;
                    current = child;
                    path = path.member(member.name());
                }
                case ValuePosition.Component.Index item -> {
                    if (!(current instanceof JsonArray array)
                            || item.index() >= array.elements().size()) return false;
                    current = array.elements().get(item.index());
                    path = path.index(item.index());
                }
            }
            unselected |= omitted.contains(path);
        }
        return unselected;
    }

    private final Map<JsonObject, Map<String, JsonValue>> objectMembers = new java.util.IdentityHashMap<>();

    private Map<String, JsonValue> members(JsonObject object) {
        return objectMembers.computeIfAbsent(object, key -> {
            Map<String, JsonValue> result = new LinkedHashMap<>();
            for (JsonMember member : key.members()) result.put(member.name(), member.value());
            return result;
        });
    }

    private static final class Children {
        private final JsonValue container;
        private final int size;
        private final Set<String> names;
        private int index;

        Children(JsonValue container) {
            this.container = container;
            if (container instanceof JsonObject object) {
                size = object.members().size();
                names = new HashSet<>();
            } else {
                size = ((JsonArray) container).elements().size();
                names = Set.of();
            }
        }
    }

    private void structural() {
        var stack = new ArrayDeque<Children>();
        var components = new ArrayList<ValuePosition.Component>();
        JsonValue current = tree.root;
        long nodes = 0;
        long entries = 0;
        while (true) {
            if (components.size() > tree.limits.maximumDepth || ++nodes > tree.limits.maximumNodes) {
                refuse(TemplateValueMismatch.STRUCTURAL_LIMIT, new ValuePosition(components));
                return;
            }
            if (current instanceof JsonArray || current instanceof JsonObject) stack.push(new Children(current));
            while (!stack.isEmpty() && stack.peek().index == stack.peek().size) stack.pop();
            if (stack.isEmpty()) return;
            while (components.size() >= stack.size()) components.removeLast();
            Children frame = stack.element();
            int index = frame.index++;
            if (frame.container instanceof JsonObject object) {
                var member = object.members().get(index);
                components.add(new ValuePosition.Component.Member(member.name()));
                if (member.name().length() > tree.limits.maximumNameCharacters) {
                    refuse(TemplateValueMismatch.STRUCTURAL_LIMIT, new ValuePosition(components));
                    return;
                }
                if (!frame.names.add(member.name())) {
                    refuse(TemplateValueMismatch.DUPLICATE_MEMBER, new ValuePosition(components));
                }
                current = member.value();
            } else {
                components.add(new ValuePosition.Component.Index(index));
                current = ((JsonArray) frame.container).elements().get(index);
            }
            if (++entries > tree.limits.maximumMembersAndItems) {
                refuse(TemplateValueMismatch.STRUCTURAL_LIMIT, new ValuePosition(components));
                return;
            }
        }
    }

    private TemplateValues object(JsonObject object, List<? extends TemplateField> fields, ValuePosition path) {
        var values = TemplateValues.builder();
        var members = members(object);
        for (TemplateField field : fields) {
            String name = field.name();
            if (field instanceof TemplateField.Part part && name.startsWith("?")) {
                condition(values, object, part, path);
                continue;
            }
            ValuePosition at = path.member(name);
            JsonValue value = members.get(name);
            if (value == null) {
                refuse(TemplateValueMismatch.MISSING_VALUE, at);
            } else if (hidden(at)) {
                values.put(name, new TemplateValue.Scalar.Hidden());
            } else {
                TemplateValue mapped = switch (field) {
                    case TemplateField.Text ignored -> scalar(value, at, null, null);
                    case TemplateField.ScalarList ignored -> list(value, at);
                    case TemplateField.Part part -> rows(value, part, at);
                };
                if (mapped != null) values.put(name, mapped);
            }
        }
        return values.build();
    }

    private void extraMembers(JsonObject object, List<? extends TemplateField> fields, ValuePosition path) {
        var declared = new HashMap<String, TemplateField>();
        for (var field : fields) {
            declared.put(field.name(), field);
            if (field instanceof TemplateField.Part part && field.name().startsWith("?")) {
                var condition = TemplateContract.Condition.parse(field.name()).orElseThrow();
                declared.putIfAbsent(condition.key(), field);
                if (condition.variant().isEmpty()) {
                    for (var child : part.fields()) declared.putIfAbsent(child.name(), child);
                }
            }
        }
        for (var member : object.members()) {
            var at = path.member(member.name());
            var field = declared.get(member.name());
            if (field == null) {
                if (scope == Scope.LAYOUT) omitted.add(at);
                else refuse(TemplateValueMismatch.UNDECLARED_VALUE, at);
            } else if (field instanceof TemplateField.Part part
                    && member.value() instanceof JsonArray array
                    && !(facts.get(at) instanceof PositionFact.Hidden)) {
                for (int index = 0; index < array.elements().size(); index++) {
                    var row = at.index(index);
                    if (array.elements().get(index) instanceof JsonObject child
                            && !(facts.get(row) instanceof PositionFact.Hidden))
                        extraMembers(child, part.fields(), row);
                }
            }
        }
    }

    private void condition(
            TemplateValues.Builder builder, JsonObject scopeObject, TemplateField.Part part, ValuePosition path) {
        var condition = TemplateContract.Condition.parse(part.name()).orElseThrow();
        var at = path.member(condition.key());
        var value = members(scopeObject).get(condition.key());
        if (value == null) {
            refuse(TemplateValueMismatch.MISSING_VALUE, at);
            return;
        }
        if (hidden(at)) {
            builder.put(part.name(), new TemplateValue.Scalar.Hidden());
            return;
        }
        usedFacts.add(at);
        if (condition.variant().isPresent()) {
            if (!(value instanceof JsonObject selected)
                    || !(facts.get(at) instanceof PositionFact.Variant variant)
                    || !variant.alternatives().contains(variant.selected())
                    || !variant.alternatives().contains(condition.variant().get())) {
                refuse(TemplateValueMismatch.INVALID_POSITION_FACT, at);
                return;
            }
            boolean matches = variant.selected().equals(condition.variant().get());
            if (matches) builder.part(part.name(), List.of(object(selected, part.fields(), at)));
            else builder.part(part.name(), List.of());
        } else {
            if (!(value instanceof JsonBoolean)
                    || !(facts.get(at) instanceof PositionFact.Scalar fact)
                    || fact.kind() != ScalarKind.BOOLEAN
                    || fact.lexical().isPresent()) {
                refuse(TemplateValueMismatch.WRONG_KIND, at);
                return;
            }
            var scopeValues = object(scopeObject, part.fields(), path);
            builder.condition(condition, value == JsonBoolean.TRUE, scopeValues);
        }
    }

    private boolean hidden(ValuePosition at) {
        if (!(facts.get(at) instanceof PositionFact.Hidden)) return false;
        usedFacts.add(at);
        return true;
    }

    private TemplateValue.@Nullable Part rows(JsonValue value, TemplateField.Part part, ValuePosition at) {
        if (!(value instanceof JsonArray array)) {
            shape(value, at);
            return null;
        }
        var rows = new ArrayList<TemplateValues>(array.elements().size());
        for (int index = 0; index < array.elements().size(); index++) {
            ValuePosition item = at.index(index);
            JsonValue row = array.elements().get(index);
            if (hidden(item)) rows.add(TemplateValues.hiddenRow());
            else if (row instanceof JsonObject object) rows.add(object(object, part.fields(), item));
            else shape(row, item);
        }
        return new TemplateValue.Part(rows);
    }

    private TemplateValue.@Nullable ScalarList list(JsonValue value, ValuePosition at) {
        if (!(value instanceof JsonArray array)) {
            if (facts.get(at) instanceof PositionFact.ScalarList declaration) settle(at, declaration.itemKind());
            shape(value, at);
            return null;
        }
        usedFacts.add(at);
        if (!(facts.get(at) instanceof PositionFact.ScalarList declaration)) {
            refuse(TemplateValueMismatch.INVALID_POSITION_FACT, at);
            return null;
        }
        var intent = intents.get(at);
        usedIntents.add(at);
        var resolved = resolve(declaration.itemKind(), intent);
        if (resolved instanceof RenderResolution.InvalidIntent) refuse(TemplateValueMismatch.INVALID_INTENT, at);
        ValuePosition narrowing =
                declaration.itemKind() == ScalarKind.MULTI_LINE_TEXT && intent == RenderIntent.TEXT ? at : null;
        var items = new ArrayList<TemplateValue.Scalar>(array.elements().size());
        for (int index = 0; index < array.elements().size(); index++) {
            ValuePosition item = at.index(index);
            if (hidden(item)) items.add(new TemplateValue.Scalar.Hidden());
            else {
                var mapped = scalar(array.elements().get(index), item, declaration.itemKind(), narrowing);
                if (mapped != null) items.add(mapped);
            }
        }
        return new TemplateValue.ScalarList(items);
    }

    private TemplateValue.@Nullable Scalar scalar(
            JsonValue value,
            ValuePosition at,
            @Nullable ScalarKind required,
            @Nullable ValuePosition collectionIntent) {
        if (value instanceof JsonObject || value instanceof JsonArray || value instanceof JsonNull) {
            if (facts.get(at) instanceof PositionFact.Scalar fact && (required == null || required == fact.kind()))
                settle(at, fact.kind());
            shape(value, at);
            return null;
        }
        usedFacts.add(at);
        if (!(facts.get(at) instanceof PositionFact.Scalar fact) || required != null && required != fact.kind()) {
            refuse(TemplateValueMismatch.INVALID_POSITION_FACT, at);
            return null;
        }
        String literal = switch (fact.kind()) {
            case DATE, INSTANT, SCALAR_TEXT ->
                value instanceof JsonString string
                                && fact.lexical().filter(string.value()::equals).isPresent()
                        ? string.value()
                        : null;
            case ONE_LINE_TEXT, MULTI_LINE_TEXT ->
                value instanceof JsonString string && fact.lexical().isEmpty() ? string.value() : null;
            case NUMBER ->
                value instanceof JsonNumber number && fact.lexical().isEmpty() ? ScalarText.number(number) : null;
            case BOOLEAN ->
                value instanceof JsonBoolean bool && fact.lexical().isEmpty()
                        ? ScalarText.bool(bool == JsonBoolean.TRUE)
                        : null;
        };
        if (literal == null) {
            refuse(TemplateValueMismatch.INVALID_POSITION_FACT, at);
            return null;
        }
        usedIntents.add(at);
        var requested = intents.get(at);
        if (collectionIntent != null && requested == RenderIntent.MARKDOWN) {
            refuse(TemplateValueMismatch.INVALID_INTENT, at);
            return null;
        }
        var resolution = resolve(fact.kind(), collectionIntent == null ? requested : RenderIntent.TEXT);
        if (!(resolution instanceof RenderResolution.Resolved resolved)) {
            refuse(TemplateValueMismatch.INVALID_INTENT, at);
            return null;
        }
        characters += literal.length();
        if (literal.length() > tree.limits.maximumSingleValueCharacters
                || characters > tree.limits.maximumTotalCharacters) {
            refuse(TemplateValueMismatch.VALUE_TOO_LONG, at);
            return null;
        }
        if (resolved.kind() == RenderKind.MARKDOWN) return new TemplateValue.Markdown(literal);
        if (fact.kind() == ScalarKind.MULTI_LINE_TEXT)
            governing.put(at, collectionIntent == null ? at : collectionIntent);
        return new TemplateValue.Text(ScalarText.normalizeLines(literal));
    }

    private void settle(ValuePosition at, ScalarKind kind) {
        usedFacts.add(at);
        if (resolve(kind, intents.get(at)) instanceof RenderResolution.Resolved) usedIntents.add(at);
    }

    private RenderResolution resolve(ScalarKind kind, @Nullable RenderIntent intent) {
        return tree.presentation.isPresent()
                ? Renderings.resolve(kind, Optional.ofNullable(intent), tree.presentation.get())
                : Renderings.resolve(kind, Optional.ofNullable(intent));
    }

    private static TemplateValueMapping.Rejected rejected(TemplateValueMatching.Mismatch mismatch) {
        DocumentRefusal.refuse(mismatch.reason(), DocumentRefusal.Stage.VALUE_MAPPING);
        return new TemplateValueMapping.Rejected(mismatch);
    }

    private void shape(JsonValue value, ValuePosition at) {
        refuse(value instanceof JsonNull ? TemplateValueMismatch.NULL_VALUE : TemplateValueMismatch.WRONG_KIND, at);
    }

    private void refuse(TemplateValueMismatch reason, ValuePosition at) {
        issues.add(reason, at);
    }
}
