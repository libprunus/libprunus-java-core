package org.libprunus.document.word.template;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.libprunus.document.template.RefusedMarker;
import org.libprunus.document.template.TemplateRefusal;
import org.libprunus.document.template.mapping.ValueConsumption;
import org.libprunus.document.template.syntax.TemplateValueMatching;
import org.libprunus.document.template.syntax.ValuePosition;
import org.libprunus.document.text.report.ReportMarkdownRefusal;
import org.libprunus.document.word.inspection.WordPlacementRefusal;
import org.libprunus.document.word.inspection.WordRejection;
import org.libprunus.document.word.markdown.content.MarkdownValues;
import org.libprunus.document.word.structure.WordLocation;
import org.libprunus.document.word.value.WordValueRefusal;

public sealed interface WordFill {
    sealed interface Failure extends WordFill {}

    final class Filled implements WordFill {
        private final ValueConsumption consumption;

        public Filled() {
            this(new ValueConsumption(List.of()));
        }

        Filled(ValueConsumption consumption) {
            this.consumption = Objects.requireNonNull(consumption);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Filled filled && consumption.equals(filled.consumption);
        }

        @Override
        public int hashCode() {
            return consumption.hashCode();
        }
    }

    final class Unfilled implements Failure {
        private final WordValueRefusal reason;
        private final String value;
        private final Optional<ValuePosition> position;
        private final Optional<ReportMarkdownRefusal> report;
        private final List<TemplateRefusal.Occurrences> occurrences;
        private final Optional<WordLocation> repeat;

        Unfilled(WordValueRefusal reason, String value) {
            this(reason, value, Optional.empty(), Optional.empty(), List.of(), Optional.empty());
        }

        private Unfilled(
                WordValueRefusal reason,
                String value,
                Optional<ValuePosition> position,
                Optional<ReportMarkdownRefusal> report,
                List<TemplateRefusal.Occurrences> occurrences,
                Optional<WordLocation> repeat) {
            this.repeat = repeat;
            this.occurrences = occurrences;
            this.reason = Objects.requireNonNull(reason);
            this.value = Objects.requireNonNull(value);
            this.position = position;
            this.report = report;
        }

        static Unfilled at(WordValueRefusal reason, ValuePosition position) {
            return new Unfilled(
                    reason, position.display(), Optional.of(position), Optional.empty(), List.of(), Optional.empty());
        }

        static Unfilled overLimit(WordAnalysis.Part part) {
            var position = ValuePosition.ROOT.member(part.name());
            return new Unfilled(
                    WordValueRefusal.TOO_MANY_ITEMS,
                    position.display(),
                    Optional.of(position),
                    Optional.empty(),
                    List.of(),
                    Optional.of(part.location()));
        }

        public Optional<WordLocation> repeat() {
            return repeat;
        }

        static Unfilled from(WordValueRefusal reason, TemplateValueMatching.Mismatch mismatch) {
            return new Unfilled(
                    reason,
                    mismatch.value(),
                    mismatch.position(),
                    Optional.empty(),
                    mismatch.occurrences(),
                    Optional.empty());
        }

        public List<TemplateRefusal.Occurrences> occurrences() {
            return occurrences;
        }

        static Unfilled inReport(ReportMarkdownRefusal refusal) {
            var position = refusal.valuePosition();
            return new Unfilled(
                    MarkdownValues.wordRefusal(refusal.reason()),
                    position.map(ValuePosition::display).orElse(""),
                    position,
                    Optional.of(refusal),
                    List.of(),
                    Optional.empty());
        }

        public WordValueRefusal reason() {
            return reason;
        }

        public String value() {
            return value;
        }

        Optional<ValuePosition> position() {
            return position;
        }

        Optional<ReportMarkdownRefusal> reportMarkdownRefusal() {
            return report;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Unfilled failure
                    && reason == failure.reason
                    && value.equals(failure.value)
                    && position.equals(failure.position)
                    && report.equals(failure.report);
        }

        @Override
        public int hashCode() {
            return Objects.hash(reason, value, position, report);
        }
    }

    /**
     * A template whose placeholders do not parse.
     *
     * @param reason what is wrong
     * @param marker the names the offending marker gives
     * @param location where the offending paragraph sits
     */
    record Refused(TemplateRefusal reason, RefusedMarker marker, WordLocation location) implements Failure {}

    record Misplaced(WordPlacementRefusal reason, WordLocation location) implements Failure {}

    record ExpansionLimit(Optional<WordLocation> repeat) implements Failure {}

    record Cancelled() implements Failure {}

    record Rejected(WordRejection reason) implements Failure {}
}
