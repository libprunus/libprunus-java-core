package org.libprunus.document.markdown;

import java.util.ArrayList;
import java.util.List;
import org.commonmark.ext.footnotes.FootnoteDefinition;
import org.commonmark.ext.footnotes.FootnoteReference;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.markdown.MarkdownEmission.Mode;
import org.libprunus.document.markdown.MarkdownInsertions.At;
import org.libprunus.document.markdown.MarkdownLiteralProjection.Range;
import org.libprunus.document.markdown.MarkdownSource.Result;
import org.libprunus.document.markdown.MarkdownSource.SectionAllowance;
import org.libprunus.document.markdown.MarkdownSource.SectionCost;

final class MarkdownPlanBuilder {
    final Reservations budget;
    private final List<MarkdownEmission> emissions = new ArrayList<>();
    private final List<Coordinate> coordinates = new ArrayList<>();
    private final List<Definition> definitions = new ArrayList<>();
    private final List<String> labels = new ArrayList<>();
    private MarkdownEmission.@Nullable BlockStart pendingBlock;
    private @Nullable Mode currentMode;

    MarkdownPlanBuilder(SectionAllowance allowance) {
        budget = new Reservations(allowance);
    }

    List<String> labels() {
        return labels;
    }

    void begin(Mode mode) {
        if (mode != currentMode) {
            budget.reserve(0);
            currentMode = mode;
        }
    }

    void split() {
        currentMode = null;
    }

    void boundary(String separator) {
        budget.reserve(0);
        marker(separator);
        split();
    }

    void coordinate(At at) {
        budget.reserve(0);
        coordinates.add(new SlotCoordinate(emissions.size(), at));
    }

    void blockCoordinate(int ordinal, int emissionStart) {
        budget.reserve(0);
        coordinates.add(new BlockCoordinate(ordinal, emissionStart));
    }

    void fragment(String value, Mode mode) {
        fragment(value, new Range(0, value.length()), mode);
    }

    void fragment(String value, Range range, Mode mode) {
        if (range.start() < range.endExclusive()) {
            add(new MarkdownEmission.Fragment(value, range, mode, true));
        }
    }

    void marker(String value) {
        if (!value.isEmpty()) {
            add(new MarkdownEmission.Fragment(value, new Range(0, value.length()), Mode.RAW, false));
        }
    }

    void retainedText(String value, Range range) {
        budget.reserve(value.length());
        currentMode = Mode.TEXT;
        fragment(value, range, Mode.TEXT);
    }

    void startBlock(MarkdownEmission.BlockStart kind) {
        pendingBlock = kind;
    }

    void add(MarkdownEmission emission) {
        if (pendingBlock != null) {
            emissions.add(pendingBlock);
            pendingBlock = null;
        }
        emissions.add(emission);
    }

    @Nullable
    Definition definition(MarkdownOccurrence occurrence, FootnoteReference reference) {
        FootnoteDefinition original = occurrence.tree.referencedDefinitions().get(reference.getLabel());
        if (original == null) {
            return null;
        }
        Definition definition = occurrence.definitions.get(original);
        if (definition == null) {
            int number = definitions.size() + 1;
            budget.reserve(MarkdownDepthSyntax.decimalDigits(number));
            labels.add(Integer.toString(number));
            definition = new Definition(occurrence, original, new MarkdownEmission.Footnote(number - 1));
            occurrence.definitions.put(original, definition);
            definitions.add(definition);
        }
        return definition;
    }

    List<Definition> definitions() {
        return definitions;
    }

    List<MarkdownEmission> emissions() {
        return emissions;
    }

    List<Coordinate> coordinates() {
        return coordinates;
    }

    static Refused misplaced(int ordinal) {
        return new Refused(new Result.Misplaced(ordinal, 0));
    }

    sealed interface Coordinate {}

    record BlockCoordinate(int ordinal, int emissionStart) implements Coordinate {}

    record SlotCoordinate(int emissionEnd, At slot) implements Coordinate {}

    record DetachedCoordinate(
            int emissionEnd, int ordinal, int start, int endExclusive, MarkdownInsertions.Position position)
            implements Coordinate {}

    record Definition(MarkdownOccurrence occurrence, FootnoteDefinition original, MarkdownEmission.Footnote label) {}

    static final class Reservations {
        private final SectionAllowance allowance;
        private long units;

        Reservations(SectionAllowance allowance) {
            this.allowance = allowance;
        }

        long units() {
            return units;
        }

        void checkCancellation() {
            if (allowance.cancelled()) {
                throw new Refused(new Result.Cancelled());
            }
        }

        void reserve(long characters) {
            checkCancellation();
            var limited = allowance.reserve(SectionCost.forRecord(characters));
            if (limited.isPresent()) {
                var reason = limited.get();
                throw new Refused(new Result.Limited(reason.counter(), reason.bound()));
            }
            units++;
        }
    }

    static final class Refused extends RuntimeException {
        final Result result;

        Refused(Result result) {
            super(null, null, false, false);
            this.result = result;
        }
    }
}
