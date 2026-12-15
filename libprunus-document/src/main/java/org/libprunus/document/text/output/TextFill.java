package org.libprunus.document.text.output;

import java.util.Optional;
import org.libprunus.document.template.RefusedMarker;
import org.libprunus.document.template.TemplatePosition;
import org.libprunus.document.template.TemplateRefusal;
import org.libprunus.document.template.TemplateValueMismatch;
import org.libprunus.document.template.syntax.TemplateValueMatching;
import org.libprunus.document.template.syntax.ValuePosition;

public sealed interface TextFill {
    record Filled(String text) implements TextFill {}

    sealed interface Failure extends TextFill {}

    record TooLarge() implements Failure {}

    final class Unfilled implements Failure {
        private final TemplateValueMatching.Mismatch mismatch;

        private Unfilled(TemplateValueMatching.Mismatch mismatch) {
            this.mismatch = java.util.Objects.requireNonNull(mismatch);
        }

        static Unfilled of(TemplateValueMatching.Mismatch mismatch) {
            return new Unfilled(mismatch);
        }

        public TemplateValueMismatch reason() {
            return mismatch.reason();
        }

        public java.util.List<TemplateRefusal.Occurrences> occurrences() {
            return mismatch.occurrences();
        }

        public String value() {
            return mismatch.value();
        }

        Optional<ValuePosition> position() {
            return mismatch.position();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Unfilled failure && mismatch.equals(failure.mismatch);
        }

        @Override
        public int hashCode() {
            return mismatch.hashCode();
        }
    }

    record Refused(TemplateRefusal reason, RefusedMarker marker, int line, int column) implements Failure {}

    record Limited(TextLimit limit, Optional<TemplatePosition> repeat) implements Failure {
        public Limited(TextLimit limit) {
            this(limit, Optional.empty());
        }
    }

    record InvalidUnicode() implements Failure {}

    record Cancelled() implements Failure {}

    final class Misplaced implements Failure {
        private final TextPlacementRefusal reason;
        private final TextPlacement placement;
        private final Optional<ValuePosition> valuePosition;

        Misplaced(TextPlacementRefusal reason, TextPlacement placement, Optional<ValuePosition> valuePosition) {
            this.reason = reason;
            this.placement = placement;
            this.valuePosition = valuePosition;
        }

        Misplaced(TextPlacementRefusal reason, TemplatePosition position) {
            this(reason, new TextPlacement.TemplateSlot(position), Optional.empty());
        }

        public TextPlacementRefusal reason() {
            return reason;
        }

        TextPlacement placement() {
            return placement;
        }

        Optional<ValuePosition> valuePosition() {
            return valuePosition;
        }

        public TemplatePosition position() {
            return placement.position();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Misplaced failure
                    && reason == failure.reason
                    && placement.equals(failure.placement)
                    && valuePosition.equals(failure.valuePosition);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(reason, placement, valuePosition);
        }
    }
}
