package org.libprunus.document.word.template;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.markdown.MarkdownBudget;
import org.libprunus.document.markdown.MarkdownShape;
import org.libprunus.document.template.TemplateValue;
import org.libprunus.document.template.TemplateValues;
import org.libprunus.document.template.mapping.HiddenText;
import org.libprunus.document.template.syntax.TemplateField;
import org.libprunus.document.template.syntax.ValuePosition;
import org.libprunus.document.word.inspection.WordLimits;
import org.libprunus.document.word.markdown.content.MarkdownValue;
import org.libprunus.document.word.markdown.content.MarkdownValues;
import org.libprunus.document.word.markdown.content.ParsedMarkdown;
import org.libprunus.document.word.packagefile.WordExpansionBudget;
import org.libprunus.document.word.structure.content.WordCharacters;
import org.libprunus.document.word.structure.content.WordIdentities;
import org.libprunus.document.word.value.WordValueRefusal;

final class WordValues {
    sealed interface Inline permits Plain, Parsed {}

    record Plain(String text) implements Inline {}

    record Parsed(ValuePosition position, ParsedMarkdown markdown) implements Inline {
        String name() {
            return position.display();
        }
    }

    record SlotValue(Inline inline, ValuePosition position, boolean visible) {}

    sealed interface Prepared permits Ready, Unready, Cancelled, SourceLimited {}

    record Ready(WordValues values, List<ValuePosition> blockPositions, WordIdentities identities)
            implements Prepared {}

    record SourceLimited() implements Prepared {}

    record Cancelled() implements Prepared {}

    record Unready(WordValueRefusal reason, ValuePosition position) implements Prepared {}

    private final Map<String, SlotValue> inlines = new HashMap<>();
    private final Map<String, List<WordValues>> parts = new HashMap<>();
    private final @Nullable WordValues root;
    private final @Nullable String hiddenLiteral;

    private WordValues(@Nullable WordValues root, @Nullable String hiddenLiteral) {
        this.root = root;
        this.hiddenLiteral = hiddenLiteral;
    }

    boolean hiddenRow() {
        return hiddenLiteral != null;
    }

    String hiddenText() {
        return Objects.requireNonNull(hiddenLiteral);
    }

    static Optional<WordAnalysis.Part> partOverItemLimit(
            List<WordAnalysis.Part> occurrences, TemplateValues values, int maximumItems) {
        long items = 0;
        for (WordAnalysis.Part occurrence : occurrences) {
            items += switch (values.value(occurrence.name())) {
                case TemplateValue.Part part -> part.items().size();
                case TemplateValue.ScalarList list -> list.items().size();
                case TemplateValue.Scalar.Hidden ignored -> 1;
                default -> throw new IllegalStateException("Expected a repeated value");
            };
            if (items > maximumItems) return Optional.of(occurrence);
        }
        return Optional.empty();
    }

    static Prepared prepare(
            List<TemplateField> fields,
            TemplateValues values,
            XWPFDocument document,
            WordLimits limits,
            WordExpansionBudget budget,
            long retainedSourceLimit) {
        BooleanSupplier stop = () -> Thread.currentThread().isInterrupted();
        var parser = MarkdownBudget.forWord(limits.effectiveMarkdownLimits(), stop);
        parser.constrainRetainedSourceCharacters(retainedSourceLimit);
        return new Preparer(document, limits, parser, HiddenText.DEFAULT, stop).prepare(fields, values, budget);
    }

    Inline inline(String name) {
        return slot(name).inline();
    }

    SlotValue slot(String name) {
        var value = inlines.get(name);
        return value == null && root != null ? root.slot(name) : Objects.requireNonNull(value);
    }

    List<WordValues> part(String name) {
        return Objects.requireNonNull(parts.get(name));
    }

    private List<WordValues> newPart(String name) {
        List<WordValues> items = new ArrayList<>();
        parts.put(name, items);
        return items;
    }

    static final class Preparer {
        final WordIdentities identities;
        private final XWPFDocument document;
        private final WordLimits limits;
        private final MarkdownBudget parser;
        private final WordValues hidden;
        private final boolean storablePlaceholder;
        private final BooleanSupplier stop;
        private final List<ValuePosition> blocks = new ArrayList<>();
        private @Nullable MarkdownValues markdown;
        private @Nullable String repeating;

        Preparer(
                XWPFDocument document,
                WordLimits limits,
                MarkdownBudget parser,
                HiddenText hidden,
                BooleanSupplier stop) {
            this.document = document;
            this.limits = limits;
            this.parser = parser;
            this.stop = stop;
            this.hidden = new WordValues(null, hidden.literal());
            storablePlaceholder = WordCharacters.isStorable(hidden.literal());
            identities = new WordIdentities(document);
        }

        Optional<org.libprunus.document.word.structure.WordLocation> repeat(List<WordAnalysis.Part> parts) {
            return parts.stream()
                    .filter(part -> part.name().equals(repeating))
                    .findFirst()
                    .map(WordAnalysis.Part::location);
        }

        MarkdownValues markdown() {
            if (markdown == null) markdown = new MarkdownValues(document, limits, identities, parser);
            return markdown;
        }

        Prepared prepare(List<TemplateField> fields, TemplateValues values, WordExpansionBudget budget) {
            var root = new WordValues(null, null);
            var failure = collect(root, fields, values, ValuePosition.ROOT, budget);
            repeating = null;
            return failure == null ? new Ready(root, blocks, identities) : failure;
        }

        private @Nullable Prepared collect(
                WordValues scope,
                List<? extends TemplateField> fields,
                TemplateValues values,
                ValuePosition parent,
                WordExpansionBudget budget) {
            for (TemplateField field : fields) {
                if (stop.getAsBoolean()) return new Cancelled();
                String name = field.name();
                if (parent.components().isEmpty()) repeating = field instanceof TemplateField.Text ? null : name;
                budget.charge(new WordExpansionBudget.Cost(1, 0), 1);
                var position = parent.member(name);
                switch (values.value(name)) {
                    case TemplateValue.Scalar.Hidden ignored
                    when !(field instanceof TemplateField.Text) -> {
                        if (!storablePlaceholder) return new Unready(WordValueRefusal.UNSTORABLE_CHARACTER, position);
                        scope.parts.put(name, List.of(hidden));
                    }
                    case TemplateValue.Scalar scalar -> {
                        var failure = scalar(scope, name, position, scalar);
                        if (failure != null) return failure;
                    }
                    case TemplateValue.ScalarList list -> {
                        var items = scope.newPart(name);
                        for (int index = 0; index < list.items().size(); index++) {
                            if (stop.getAsBoolean()) return new Cancelled();
                            budget.charge(new WordExpansionBudget.Cost(1, 0), 1);
                            var item = new WordValues(scope, null);
                            items.add(item);
                            var failure = scalar(
                                    item,
                                    name,
                                    position.index(index),
                                    list.items().get(index));
                            if (failure != null) return failure;
                        }
                    }
                    case TemplateValue.Part part -> {
                        var items = scope.newPart(name);
                        for (int index = 0; index < part.items().size(); index++) {
                            if (stop.getAsBoolean()) return new Cancelled();
                            budget.charge(new WordExpansionBudget.Cost(1, 0), 1);
                            var row = part.items().get(index);
                            if (row.rowState() == TemplateValues.RowState.HIDDEN) {
                                if (!storablePlaceholder)
                                    return new Unready(WordValueRefusal.UNSTORABLE_CHARACTER, position.index(index));
                                items.add(hidden);
                            } else {
                                var item = new WordValues(null, null);
                                items.add(item);
                                var failure = collect(
                                        item,
                                        ((TemplateField.Part) field).fields(),
                                        row,
                                        position.index(index),
                                        budget);
                                if (failure != null) return failure;
                            }
                        }
                    }
                }
            }
            return null;
        }

        private @Nullable Prepared scalar(
                WordValues scope, String name, ValuePosition position, TemplateValue.Scalar scalar) {
            if (stop.getAsBoolean()) return new Cancelled();
            String text = switch (scalar) {
                case TemplateValue.Text plain -> plain.text();
                case TemplateValue.Markdown formatted -> formatted.markdown();
                case TemplateValue.Scalar.Hidden ignored -> hidden.hiddenText();
            };
            if (!WordCharacters.isStorable(text)) return new Unready(WordValueRefusal.UNSTORABLE_CHARACTER, position);
            if (!(scalar instanceof TemplateValue.Markdown)) {
                if (!limits.allowsValue(text)) return new Unready(WordValueRefusal.VALUE_TOO_LONG, position);
                scope.inlines.put(
                        name,
                        new SlotValue(new Plain(text), position, !(scalar instanceof TemplateValue.Scalar.Hidden)));
                return null;
            }
            return switch (markdown().parse(text)) {
                case MarkdownValue.Parsed parsed -> {
                    if (parsed.markdown().shape() == MarkdownShape.BLOCK) {
                        if (scope.root != null) yield new Unready(WordValueRefusal.LIST_ITEM_HAS_BLOCKS, position);
                        blocks.add(position);
                    }
                    scope.inlines.put(name, new SlotValue(new Parsed(position, parsed.markdown()), position, true));
                    yield null;
                }
                case MarkdownValue.SourceLimited ignored -> new SourceLimited();
                case MarkdownValue.Cancelled ignored -> new Cancelled();
                case MarkdownValue.Refused failure -> new Unready(failure.reason(), position);
            };
        }
    }
}
