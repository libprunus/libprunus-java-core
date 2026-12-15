package org.libprunus.document.template.syntax;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.libprunus.document.template.PlacedField;

/** Collects where markers sit; only a template that declared without refusal is placed. */
public final class FieldPlaces<P> {
    private final Map<String, List<P>> topLevel = new HashMap<>();
    private final Map<String, Map<String, List<P>>> itemsByPart = new HashMap<>();
    private Map<String, List<P>> scope = topLevel;

    public void add(TemplateSegment.Marker marker, P place) {
        scope = switch (marker.kind()) {
            case TEXT, SCALAR_LIST -> {
                placesOf(scope, marker.name()).add(place);
                yield scope;
            }
            case PART_START -> {
                placesOf(topLevel, marker.name()).add(place);
                yield itemsByPart.computeIfAbsent(marker.name(), FieldPlaces::newScope);
            }
            case PART_END -> topLevel;
        };
    }

    public List<PlacedField<P>> place(List<TemplateField> fields) {
        List<PlacedField<P>> placed = new ArrayList<>(fields.size());
        for (TemplateField field : fields) {
            switch (field) {
                case TemplateField.Text text ->
                    placed.add(new PlacedField.Text<>(text.name(), placesOf(topLevel, text.name())));
                case TemplateField.Part part ->
                    placed.add(new PlacedField.Part<>(part.name(), placesOf(topLevel, part.name()), items(part)));
                case TemplateField.ScalarList list ->
                    placed.add(new PlacedField.ScalarList<>(list.name(), placesOf(topLevel, list.name())));
            }
        }
        return placed;
    }

    private List<PlacedField.Text<P>> items(TemplateField.Part part) {
        Map<String, List<P>> items = Objects.requireNonNull(itemsByPart.get(part.name()));
        List<PlacedField.Text<P>> placed = new ArrayList<>(part.fields().size());
        for (TemplateField.Text item : part.fields()) {
            placed.add(new PlacedField.Text<>(item.name(), placesOf(items, item.name())));
        }
        return placed;
    }

    private static <P> List<P> placesOf(Map<String, List<P>> scope, String name) {
        return scope.computeIfAbsent(name, ignored -> new ArrayList<>());
    }

    private static <P> Map<String, List<P>> newScope(String ignored) {
        return new HashMap<>();
    }
}
