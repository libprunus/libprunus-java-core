package org.libprunus.document.template.syntax;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.template.TemplateRefusal;
import org.libprunus.document.template.TemplateValue;
import org.libprunus.document.template.TemplateValueMismatch;
import org.libprunus.document.template.TemplateValues;

public final class TemplateValueMatching {
    private TemplateValueMatching() {}

    public static final class Issues {
        private static final class Count {
            final ValuePosition first;
            long total;

            Count(ValuePosition first) {
                this.first = first;
            }
        }

        private final Map<TemplateValueMismatch, Count> counts = new EnumMap<>(TemplateValueMismatch.class);
        private @Nullable TemplateValueMismatch primary;

        public Issues() {}

        public void add(TemplateValueMismatch reason, ValuePosition position) {
            counts.computeIfAbsent(reason, ignored -> new Count(position)).total++;
            if (primary == null || reason.priority() < primary.priority()) primary = reason;
        }

        public Optional<Mismatch> failure() {
            var reason = primary;
            if (reason == null) return Optional.empty();
            var summary = counts.entrySet().stream()
                    .map(entry -> new TemplateRefusal.Occurrences(
                            entry.getKey(),
                            entry.getValue().total,
                            entry.getValue().first.display()))
                    .toList();
            return Optional.of(new Mismatch(reason, Objects.requireNonNull(counts.get(reason)).first, summary));
        }
    }

    public static final class Mismatch {
        private final TemplateValueMismatch reason;
        private final @Nullable String display;
        private final @Nullable ValuePosition position;
        private final List<TemplateRefusal.Occurrences> occurrences;

        public Mismatch(TemplateValueMismatch reason, String value) {
            this.reason = Objects.requireNonNull(reason);
            display = Objects.requireNonNull(value);
            position = null;
            occurrences = List.of(new TemplateRefusal.Occurrences(reason, 1, value));
        }

        private Mismatch(
                TemplateValueMismatch reason, ValuePosition position, List<TemplateRefusal.Occurrences> occurrences) {
            this.occurrences = occurrences;
            this.reason = Objects.requireNonNull(reason);
            this.position = Objects.requireNonNull(position);
            display = null;
        }

        public static Mismatch at(TemplateValueMismatch reason, ValuePosition position) {
            return new Mismatch(
                    reason, position, List.of(new TemplateRefusal.Occurrences(reason, 1, position.display())));
        }

        public List<TemplateRefusal.Occurrences> occurrences() {
            return occurrences;
        }

        public TemplateValueMismatch reason() {
            return reason;
        }

        public String value() {
            return position == null ? Objects.requireNonNull(display) : position.display();
        }

        public Optional<ValuePosition> position() {
            return Optional.ofNullable(position);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Mismatch that
                    && reason == that.reason
                    && Objects.equals(display, that.display)
                    && Objects.equals(position, that.position);
        }

        @Override
        public int hashCode() {
            return Objects.hash(reason, display, position);
        }
    }

    public static Optional<Mismatch> mismatch(TemplateValues values, List<TemplateField> fields) {
        Match match = new Match();
        match.object(values, fields, ValuePosition.ROOT);
        extras(values, fieldsByName(fields), ValuePosition.ROOT, match);
        return match.issues.failure();
    }

    private static Map<String, TemplateField> fieldsByName(List<? extends TemplateField> fields) {
        Map<String, TemplateField> names = new HashMap<>();
        for (var field : fields) names.put(field.name(), field);
        return names;
    }

    private static void extras(TemplateValues row, Map<String, TemplateField> fields, ValuePosition path, Match match) {
        for (var entry : row.values().entrySet()) {
            var field = fields.get(entry.getKey());
            if (field == null) match.refuse(TemplateValueMismatch.UNDECLARED_VALUE, path.member(entry.getKey()));
            if (field instanceof TemplateField.Part part && entry.getValue() instanceof TemplateValue.Part rows) {
                var shape = fieldsByName(part.fields());
                var at = path.member(entry.getKey());
                for (int index = 0; index < rows.items().size(); index++) {
                    extras(rows.items().get(index), shape, at.index(index), match);
                }
            }
        }
    }

    private static final class Match {
        private static final int NO_ITEM = -1;

        private final Issues issues = new Issues();
        private long characters;

        private void refuse(TemplateValueMismatch reason, ValuePosition position) {
            issues.add(reason, position);
        }

        private void object(TemplateValues row, List<? extends TemplateField> fields, ValuePosition path) {
            if (row.rowState() == TemplateValues.RowState.HIDDEN) return;
            for (TemplateField field : fields) {
                ValuePosition at = path.member(field.name());
                TemplateValue value = row.values().get(field.name());
                if (value == null) {
                    refuse(TemplateValueMismatch.MISSING_VALUE, at);
                } else if (!(value instanceof TemplateValue.Scalar.Hidden)) {
                    switch (field) {
                        case TemplateField.Text ignored -> {
                            if (value instanceof TemplateValue.Scalar scalar) measure(scalar, at, NO_ITEM);
                            else refuse(TemplateValueMismatch.WRONG_KIND, at);
                        }
                        case TemplateField.ScalarList ignored -> {
                            if (value instanceof TemplateValue.ScalarList list) {
                                for (int index = 0; index < list.items().size(); index++) {
                                    measure(list.items().get(index), at, index);
                                }
                            } else refuse(TemplateValueMismatch.WRONG_KIND, at);
                        }
                        case TemplateField.Part part -> {
                            if (value instanceof TemplateValue.Part rows) {
                                for (int index = 0; index < rows.items().size(); index++) {
                                    object(rows.items().get(index), part.fields(), at.index(index));
                                }
                            } else refuse(TemplateValueMismatch.WRONG_KIND, at);
                        }
                    }
                }
            }
        }

        private void measure(TemplateValue.Scalar scalar, ValuePosition parent, int index) {
            int length = switch (scalar) {
                case TemplateValue.Text text -> text.text().length();
                case TemplateValue.Markdown markdown -> markdown.markdown().length();
                case TemplateValue.Scalar.Hidden ignored -> 0;
            };
            characters += length;
            boolean over = length > ValueCharacterLimits.MAXIMUM_SINGLE_VALUE_CHARACTERS
                    || characters > ValueCharacterLimits.MAXIMUM_TOTAL_CHARACTERS;
            if (over) {
                refuse(TemplateValueMismatch.VALUE_TOO_LONG, index == NO_ITEM ? parent : parent.index(index));
            }
        }
    }
}
