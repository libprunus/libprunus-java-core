package org.libprunus.document.markdown;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import org.libprunus.document.markdown.MarkdownLiteralProjection.Range;
import org.libprunus.document.markdown.MarkdownPlanBuilder.Coordinate;
import org.libprunus.document.markdown.MarkdownPlanBuilder.DetachedCoordinate;
import org.libprunus.document.markdown.MarkdownPlanBuilder.Reservations;
import org.libprunus.document.markdown.MarkdownPlanBuilder.SlotCoordinate;

record MarkdownPart(
        List<MarkdownEmission> emissions,
        int bodyEnd,
        List<Coordinate> coordinates,
        List<String> localLabels,
        List<String> labels,
        int sectionOrdinal) {
    MarkdownPart(MarkdownPlanBuilder builder, int bodyEnd) {
        this(builder, bodyEnd, List.copyOf(builder.labels()));
    }

    private MarkdownPart(MarkdownPlanBuilder builder, int bodyEnd, List<String> labels) {
        this(List.copyOf(builder.emissions()), bodyEnd, List.copyOf(builder.coordinates()), labels, labels, -1);
    }

    boolean hasBody() {
        return bodyEnd != 0;
    }

    MarkdownPart detach(Reservations budget) {
        List<MarkdownEmission> detached = emissions;
        List<Coordinate> locations = coordinates;
        int coordinate = 0;
        for (int index = 0; index <= emissions.size(); index++) {
            budget.checkCancellation();
            while (coordinate < coordinates.size()) {
                var original = coordinates.get(coordinate);
                if (original instanceof SlotCoordinate slot) {
                    if (slot.emissionEnd() > index) {
                        break;
                    }
                    budget.reserve(0);
                    if (locations == coordinates) {
                        locations = new ArrayList<>(coordinates);
                    }
                    var at = slot.slot();
                    locations.set(
                            coordinate,
                            new DetachedCoordinate(index, at.ordinal(), at.start(), at.endExclusive(), at.position()));
                }
                coordinate++;
            }
            if (index < emissions.size() && emissions.get(index) instanceof MarkdownEmission.Fragment fragment) {
                var range = fragment.range();
                int length = range.endExclusive() - range.start();
                if (length != fragment.value().length()) {
                    budget.reserve(length);
                    if (detached == emissions) {
                        detached = new ArrayList<>(emissions);
                    }
                    detached.set(
                            index,
                            new MarkdownEmission.Fragment(
                                    fragment.value().substring(range.start(), range.endExclusive()),
                                    new Range(0, length),
                                    fragment.mode(),
                                    fragment.sourceText()));
                }
            }
        }
        return detached == emissions && locations == coordinates
                ? this
                : new MarkdownPart(
                        List.copyOf(detached), bodyEnd, List.copyOf(locations), localLabels, labels, sectionOrdinal);
    }

    long retainedCharacters(IdentityHashMap<String, Boolean> counted, Reservations budget) {
        long characters = 0;
        for (var emission : emissions) {
            budget.checkCancellation();
            String text = switch (emission) {
                case MarkdownEmission.Fragment fragment when fragment.sourceText() -> fragment.value();
                case MarkdownEmission.IndentedCode code -> code.literal();
                default -> "";
            };
            if (!text.isEmpty() && counted.put(text, Boolean.TRUE) == null) {
                characters += text.length();
            }
        }
        for (var label : localLabels) {
            characters += label.length();
        }
        if (sectionOrdinal >= 0) {
            for (var label : labels) {
                characters += label.length();
            }
        }
        return characters;
    }

    int mappedIdentities() {
        return sectionOrdinal < 0 ? 0 : labels.size();
    }

    MarkdownPart place(int ordinal, int precedingIdentities, Reservations budget) {
        List<String> mapped = new ArrayList<>();
        for (int index = 0; index < labels.size(); index++) {
            int number = Math.addExact(precedingIdentities, index + 1);
            budget.reserve(MarkdownDepthSyntax.decimalDigits(number));
            mapped.add(Integer.toString(number));
        }
        return new MarkdownPart(emissions, bodyEnd, coordinates, localLabels, List.copyOf(mapped), ordinal);
    }

    void project(MarkdownVisible.Projection projection, int start, int end) {
        for (int index = start; index < end; index++) projection.read(emissions.get(index), labels);
    }

    void appendBody(MarkdownEmission.Writer writer) {
        append(writer, 0, bodyEnd);
    }

    void appendDefinitions(MarkdownEmission.Writer writer) {
        append(writer, bodyEnd, emissions.size());
    }

    private void append(MarkdownEmission.Writer writer, int start, int end) {
        writer.labels(labels);
        for (int index = start; index < end; index++) {
            emissions.get(index).append(writer);
        }
    }
}
