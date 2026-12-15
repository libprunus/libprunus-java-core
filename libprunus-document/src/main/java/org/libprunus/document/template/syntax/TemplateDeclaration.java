package org.libprunus.document.template.syntax;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.libprunus.document.template.RefusedMarker;
import org.libprunus.document.template.TemplateRefusal;

public final class TemplateDeclaration {
    private enum FieldKind {
        TEXT,
        SCALAR_LIST,
        PART
    }

    private sealed interface Scope {
        record TopLevel() implements Scope {}

        record InPart(String name) implements Scope {}
    }

    /**
     * Why a template's markers do not declare its fields.
     *
     * @param reason what is wrong
     * @param marker the names the refused marker gives
     */
    public record Refusal(TemplateRefusal reason, RefusedMarker marker) {
        public static Refusal lexical(TemplateRefusal reason) {
            return new Refusal(reason, new RefusedMarker.Unnamed());
        }
    }

    private static final Scope TOP_LEVEL = new Scope.TopLevel();

    private final Map<String, FieldKind> kinds = new LinkedHashMap<>();
    private final Map<String, Set<String>> itemNamesByPart = new LinkedHashMap<>();
    private Scope scope = TOP_LEVEL;

    private TemplateDeclaration() {}

    public static TemplateDeclaration create() {
        return new TemplateDeclaration();
    }

    public Optional<Refusal> add(TemplateSegment.Marker marker) {
        String name = marker.name();
        return switch (marker.kind()) {
            case TEXT ->
                switch (scope) {
                    case Scope.TopLevel _ -> declare(name, FieldKind.TEXT);
                    case Scope.InPart part -> addItem(part.name(), name);
                };
            case SCALAR_LIST ->
                switch (scope) {
                    case Scope.TopLevel ignored -> declare(name, FieldKind.SCALAR_LIST);
                    case Scope.InPart part -> refuseInside(TemplateRefusal.SCALAR_LIST_IN_PART, part, name);
                };
            case PART_START -> startPart(name);
            case PART_END -> endPart(name);
        };
    }

    public Optional<Refusal> finish() {
        return switch (scope) {
            case Scope.TopLevel _ -> Optional.empty();
            case Scope.InPart part -> refuse(TemplateRefusal.UNCLOSED_PART, new RefusedMarker.Named(part.name()));
        };
    }

    public List<TemplateField> fields() {
        List<TemplateField> fields = new ArrayList<>(kinds.size());
        kinds.forEach((name, kind) -> fields.add(
                switch (kind) {
                    case TEXT -> new TemplateField.Text(name);
                    case SCALAR_LIST -> new TemplateField.ScalarList(name);
                    case PART ->
                        new TemplateField.Part(
                                name,
                                itemNamesByPart.getOrDefault(name, Set.of()).stream()
                                        .map(TemplateField.Text::new)
                                        .toList());
                }));
        return fields;
    }

    private Optional<Refusal> declare(String name, FieldKind kind) {
        FieldKind existing = kinds.putIfAbsent(name, kind);
        return existing == null || existing == kind
                ? Optional.empty()
                : refuse(TemplateRefusal.CONFLICTING_FIELD, new RefusedMarker.Named(name));
    }

    private Optional<Refusal> addItem(String part, String name) {
        itemNamesByPart.computeIfAbsent(part, TemplateDeclaration::newItemNames).add(name);
        return Optional.empty();
    }

    private Optional<Refusal> startPart(String name) {
        if (scope instanceof Scope.InPart open) {
            return refuseInside(TemplateRefusal.NESTED_PART, open, name);
        }
        Optional<Refusal> conflict = declare(name, FieldKind.PART);
        if (conflict.isEmpty()) {
            scope = new Scope.InPart(name);
            itemNamesByPart.computeIfAbsent(name, TemplateDeclaration::newItemNames);
        }
        return conflict;
    }

    private Optional<Refusal> endPart(String name) {
        return switch (scope) {
            case Scope.TopLevel _ -> refuse(TemplateRefusal.UNEXPECTED_PART_END, new RefusedMarker.Named(name));
            case Scope.InPart part
            when !org.libprunus.document.template.TemplateContract.Condition.end(part.name())
                    .equals(name) -> refuseInside(TemplateRefusal.MISMATCHED_PART_END, part, name);
            case Scope.InPart _ -> {
                scope = TOP_LEVEL;
                yield Optional.empty();
            }
        };
    }

    private static Set<String> newItemNames(String ignored) {
        return new LinkedHashSet<>();
    }

    private static Optional<Refusal> refuseInside(TemplateRefusal reason, Scope.InPart open, String name) {
        return refuse(reason, new RefusedMarker.InOpenPart(name, open.name()));
    }

    private static Optional<Refusal> refuse(TemplateRefusal reason, RefusedMarker marker) {
        return Optional.of(new Refusal(reason, marker));
    }
}
