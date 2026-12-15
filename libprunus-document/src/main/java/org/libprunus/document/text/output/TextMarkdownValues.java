package org.libprunus.document.text.output;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.DocumentRefusal;
import org.libprunus.document.markdown.MarkdownInsertions;
import org.libprunus.document.markdown.MarkdownParse;
import org.libprunus.document.markdown.MarkdownParsing;
import org.libprunus.document.markdown.MarkdownPlainText;
import org.libprunus.document.markdown.MarkdownSource;
import org.libprunus.document.markdown.MarkdownTree;
import org.libprunus.document.rendering.MarkdownRefusal;
import org.libprunus.document.template.TemplatePosition;
import org.libprunus.document.template.TemplateValue;
import org.libprunus.document.template.TemplateValueMismatch;
import org.libprunus.document.template.mapping.HiddenText;
import org.libprunus.document.template.mapping.TemplateValueMapping;
import org.libprunus.document.template.mapping.ValueConsumption;
import org.libprunus.document.template.mapping.ValueUse;
import org.libprunus.document.template.syntax.TemplateCursor;
import org.libprunus.document.template.syntax.TemplateNode;
import org.libprunus.document.template.syntax.TemplateRenderer;
import org.libprunus.document.template.syntax.TemplateValueMatching;
import org.libprunus.document.template.syntax.ValuePosition;
import org.libprunus.document.text.preparation.TextPreparationAllowance;
import org.libprunus.document.text.report.FrozenReportSection;
import org.libprunus.document.text.report.ReportMarkdownRefusal;

final class TextMarkdownValues implements TemplateRenderer.Sink {
    static final MarkdownSource.SectionCost WORK = new MarkdownSource.SectionCost(1, 0);
    final TextPreparationAllowance.Ledger ledger;
    final LinkedHashSet<ValueConsumption.Use> uses = new LinkedHashSet<>();
    final List<Object> plain = new ArrayList<>();
    private final Map<ValuePosition, MarkdownTree> parsed = new HashMap<>();
    private final List<Slot> slots = new ArrayList<>();
    private final StringBuilder template = new StringBuilder();
    private final TextLimits limits;
    private final OptionalInt section;
    private final HiddenText hidden;
    private final TextOutputKind output;
    private final TemplateValueMapping.@Nullable Mapped mapped;
    private final String original;

    TextMarkdownValues(
            TextPreparationAllowance.Ledger ledger,
            TextLimits limits,
            OptionalInt section,
            HiddenText hidden,
            TextOutputKind output,
            TemplateValueMapping.@Nullable Mapped mapped,
            String original) {
        this.ledger = ledger;
        this.limits = limits;
        this.section = section;
        this.hidden = hidden;
        this.output = output;
        this.mapped = mapped;
        this.original = original;
    }

    private record Slot(
            int start, int originalOffset, @Nullable ValuePosition position, TemplateValue.Scalar value) {}

    private int repeatOffset = -1;

    @Override
    public void startRepeat(int offset) {
        repeatOffset = offset;
    }

    @Override
    public void endRepeat() {
        repeatOffset = -1;
    }

    @Override
    public void unit() {
        try {
            reserve(ledger, WORK);
        } catch (Failure failure) {
            if (repeatOffset < 0) throw failure;
            var position = Optional.of(new TemplateCursor(original).at(repeatOffset));
            if (failure.outcome instanceof TextPreparation.Limited limited) {
                throw new Failure(new TextPreparation.Limited(limited.counter(), position));
            }
            if (failure.outcome instanceof TextPreparation.Refused refused
                    && refused.failure() instanceof TextFill.Limited limited) {
                throw Failure.upstream(new TextFill.Limited(limited.limit(), position));
            }
            throw failure;
        }
    }

    @Override
    public void literal(String text) {
        if (output == TextOutputKind.PLAIN_TEXT) plain.add(text);
        else templateText(text);
    }

    private void templateText(String text) {
        long next = (long) template.length() + text.length();
        if (next > 0 && (template.isEmpty() ? text.startsWith("\uFEFF") : template.charAt(0) == '\uFEFF')) next--;
        long individual = Math.min(
                limits.markdownLimits().maximumSourceCharacters(),
                ledger.member().remaining(TextPreparationAllowance.Counter.MARKDOWN_SOURCE_CHARACTERS));
        long batch = ledger.remainingBatchCharacters();
        if (next > Math.min(individual, batch)) {
            MarkdownRefusal.SOURCE_LIMIT.log(DocumentRefusal.Stage.SOURCE_ADMISSION);
            if (MarkdownSource.SectionBound.binding(batch, individual) == MarkdownSource.SectionBound.BATCH)
                throw Failure.batch(TextPreparationAllowance.Counter.MARKDOWN_SOURCE_CHARACTERS);
            throw parseFailure(MarkdownRefusal.SOURCE_LIMIT, Optional.empty());
        }
        template.append(text);
    }

    @Override
    public void repeat(ValuePosition position) {
        use(position, ValueUse.REPEAT_COUNT);
    }

    void use(ValuePosition position, ValueUse purpose) {
        var use = new ValueConsumption.Use(position, purpose);
        if (!uses.contains(use)) {
            unit();
            uses.add(use);
        }
    }

    @Override
    public void slot(int offset, ValuePosition position, TemplateValue.Scalar value) {
        if (!(value instanceof TemplateValue.Scalar.Hidden)) {
            use(position, ValueUse.INSERTED);
            if (mapped != null) mapped.governingIntent(position).ifPresent(at -> use(at, ValueUse.EFFECTIVE_INTENT));
        }
        if (output == TextOutputKind.PLAIN_TEXT) {
            switch (value) {
                case TemplateValue.Text text -> literal(text.text());
                case TemplateValue.Scalar.Hidden ignored -> literal(hidden.literal());
                case TemplateValue.Markdown markdown -> {
                    plain.add(valueTree(position, markdown));
                }
            }
        } else placeholder(offset, position, value);
    }

    void inspect(List<TemplateNode> nodes) {
        for (var node : nodes) {
            switch (node) {
                case TemplateNode.Literal text -> templateText(text.text());
                case TemplateNode.Field field -> placeholder(field.offset(), null, new TemplateValue.Text(""));
                case TemplateNode.Repeat repeat -> inspect(repeat.body());
                case TemplateNode.ListPrototype prototype -> inspect(prototype.body());
            }
        }
    }

    private void placeholder(int offset, @Nullable ValuePosition position, TemplateValue.Scalar value) {
        int start = template.length();
        templateText("x");
        slots.add(new Slot(start, offset, position, value));
    }

    private MarkdownTree valueTree(ValuePosition position, TemplateValue.Markdown value) {
        return parsed.computeIfAbsent(position, at -> parse(value.markdown(), Optional.of(at)));
    }

    MarkdownTree parse(String source, Optional<ValuePosition> at) {
        unit();
        return switch (MarkdownParsing.parse(source, ledger.parser())) {
            case MarkdownParse.Parsed parsedValue -> parsedValue.tree();
            case MarkdownParse.Refused refused -> {
                if (ledger.parser().batchBound(refused.reason())) {
                    throw Failure.batch(TextPreparationAllowance.Counter.MARKDOWN_SOURCE_CHARACTERS);
                }
                throw parseFailure(refused.reason(), at);
            }
        };
    }

    private Failure parseFailure(MarkdownRefusal reason, Optional<ValuePosition> at) {
        if (reason == MarkdownRefusal.CANCELLED) return Failure.upstream(new TextFill.Cancelled());
        if (reason == MarkdownRefusal.NODE_LIMIT && section.isEmpty()) {
            return Failure.upstream(new TextFill.Limited(TextLimit.NODE_LIMIT));
        }
        return section.isPresent()
                ? new Failure(
                        new TextPreparation.ReportRefused(new ReportMarkdownRefusal(reason, section.getAsInt(), at)))
                : Failure.upstream(markdownFailure(reason, at));
    }

    private MarkdownInsertions.Result.Located locate(MarkdownTree tree) {
        var ranges = new ArrayList<MarkdownInsertions.Slot>(slots.size());
        int byteOrderMarkLength = !template.isEmpty() && template.charAt(0) == '\uFEFF' ? 1 : 0;
        for (int index = 0; index < slots.size(); index++) {
            int start = slots.get(index).start - byteOrderMarkLength;
            ranges.add(MarkdownInsertions.Slot.builder()
                    .ordinal(index)
                    .start(start)
                    .endExclusive(start + 1)
                    .build());
        }
        return switch (MarkdownInsertions.locate(tree, ranges)) {
            case MarkdownInsertions.Result.Located located -> located;
            case MarkdownInsertions.Result.Misplaced misplaced -> throw misplacedSlot(misplaced.ordinal());
        };
    }

    void inspectPlacement() {
        if (!template.isEmpty()) locate(parse(template.toString(), Optional.empty()));
    }

    private static TextFill.Failure markdownFailure(MarkdownRefusal reason, Optional<ValuePosition> valuePosition) {
        return switch (reason) {
            case CANCELLED -> new TextFill.Cancelled();
            case SOURCE_LIMIT ->
                valuePosition
                        .<TextFill.Failure>map(at -> TextFill.Unfilled.of(
                                TemplateValueMatching.Mismatch.at(TemplateValueMismatch.VALUE_TOO_LONG, at)))
                        .orElseGet(() -> new TextFill.Limited(TextLimit.MARKDOWN_STRUCTURE));
            default -> new TextFill.Limited(TextLimit.MARKDOWN_STRUCTURE);
        };
    }

    private Failure misplacedSlot(int ordinal) {
        Slot slot = slots.get(ordinal);
        TemplatePosition at = new TemplateCursor(original).at(slot.originalOffset);
        return misplaced(at, Optional.ofNullable(slot.position));
    }

    Failure misplaced(TemplatePosition at, Optional<ValuePosition> value) {
        TextPlacement placement = section.isPresent()
                ? new TextPlacement.ReportSection(section.getAsInt(), at)
                : new TextPlacement.TemplateSlot(at);
        return Failure.upstream(new TextFill.Misplaced(TextPlacementRefusal.MARKDOWN_POSITION, placement, value));
    }

    TextPreparation finish(List<TextRequest.ReportSection> sections) {
        int mainUses = uses.size();
        PreparedText.Content content;
        if (output == TextOutputKind.PLAIN_TEXT) {
            var initial = emission(plain);
            for (var entry : sections) {
                unit();
                inherit(entry.content());
            }
            TemplateUtf8.Emission fragments = sections.isEmpty()
                    ? initial
                    : target -> {
                        var body = new FirstFragment(target);
                        initial.append(body);
                        for (var entry : sections) {
                            String text = ((FrozenReportSection.Plain) entry.content()).text();
                            if (text.isEmpty()) continue;
                            if (body.emitted) target.accept("\n\n");
                            body.accept(text);
                        }
                    };
            content = new PreparedText.Content(fragments, fragments, null);
        } else {
            MarkdownTree tree = template.isEmpty() ? null : parse(template.toString(), Optional.empty());
            var result = tree == null ? MarkdownSource.planBlocks(List.of(), ledger) : plan(tree);
            MarkdownSource.Plan main = accepted(result);
            var plan = sections.isEmpty() ? main : compose(main, sections);
            TemplateUtf8.Emission source = fragments -> MarkdownSource.append(plan, fragments);
            TemplateUtf8.Emission visible;
            if (slots.isEmpty() && sections.isEmpty()) {
                visible = fragments -> {
                    if (tree != null) MarkdownPlainText.append(tree, fragments);
                };
            } else {
                visible = fragments -> MarkdownPlainText.append(plan, fragments);
            }
            content = new PreparedText.Content(source, visible, plan);
        }
        return prepared(content, List.of(), mainUses);
    }

    private static final class FirstFragment implements Consumer<String> {
        private final Consumer<String> target;
        private boolean emitted;

        FirstFragment(Consumer<String> target) {
            this.target = target;
        }

        @Override
        public void accept(String fragment) {
            if (!fragment.isEmpty()) {
                target.accept(fragment);
                emitted = true;
            }
        }
    }

    private MarkdownSource.Result plan(MarkdownTree tree) {
        var located = locate(tree);
        List<MarkdownSource.Insertion> values = new ArrayList<>(slots.size());
        for (int index = 0; index < slots.size(); index++) {
            Slot slot = slots.get(index);
            var at = located.positions().get(index);
            values.add(
                    switch (slot.value) {
                        case TemplateValue.Text text -> new MarkdownSource.Insertion.Text(at, text.text());
                        case TemplateValue.Scalar.Hidden ignored ->
                            new MarkdownSource.Insertion.Text(at, hidden.literal());
                        case TemplateValue.Markdown markdown ->
                            new MarkdownSource.Insertion.Markdown(
                                    at, valueTree(java.util.Objects.requireNonNull(slot.position), markdown));
                    });
        }
        return MarkdownSource.plan(tree, values, ledger);
    }

    MarkdownSource.Plan accepted(MarkdownSource.Result result) {
        return switch (result) {
            case MarkdownSource.Result.Ready ready -> ready.plan();
            case MarkdownSource.Result.Misplaced misplaced -> throw misplacedSlot(misplaced.ordinal());
            case MarkdownSource.Result.TemplateMisplaced ignored ->
                throw new Failure(new TextPreparation.TemplateMisplaced());
            case MarkdownSource.Result.Limited limited -> throw limit(limited.counter(), limited.bound());
            case MarkdownSource.Result.Cancelled ignored -> throw Failure.upstream(new TextFill.Cancelled());
        };
    }

    private MarkdownSource.Plan compose(MarkdownSource.Plan main, List<TextRequest.ReportSection> sections) {
        var placed = new ArrayList<MarkdownSource.PlacedSection>();
        for (var section : sections) {
            checkActive(ledger.stop());
            var content = (FrozenReportSection.Markdown) section.content();
            placed.add(new MarkdownSource.PlacedSection(section.sectionOrdinal(), content.section()));
            inherit(content);
        }
        return switch (MarkdownSource.compose(main, placed, ledger)) {
            case MarkdownSource.Composition.Ready ready -> ready.plan();
            case MarkdownSource.Composition.Limited limited -> throw limit(limited.counter(), limited.bound());
            case MarkdownSource.Composition.Cancelled ignored -> throw Failure.upstream(new TextFill.Cancelled());
        };
    }

    private void inherit(FrozenReportSection section) {
        uses.addAll(section.consumption().uses());
    }

    static TemplateUtf8.Emission emission(List<Object> entries) {
        var records = List.copyOf(entries);
        return fragments -> records.forEach(entry -> replay(entry, fragments));
    }

    static void replay(Object entry, Consumer<String> fragments) {
        switch (entry) {
            case String literal -> fragments.accept(literal);
            case MarkdownTree tree -> MarkdownPlainText.appendForExport(tree, fragments);
            default -> throw new IllegalStateException("Unexpected plain entry");
        }
    }

    TextPreparation prepared(PreparedText.Content content, List<Integer> labels) {
        return prepared(content, labels, uses.size());
    }

    private TextPreparation prepared(PreparedText.Content content, List<Integer> labels, int mainUses) {
        return new TextPreparation.Ready(
                new PreparedText(content, new ValueConsumption(List.copyOf(uses)), mainUses, labels, limits, ledger));
    }

    static void reserve(TextPreparationAllowance.Ledger ledger, MarkdownSource.SectionCost cost) {
        checkActive(ledger.stop());
        ledger.reserve(cost).ifPresent(limited -> {
            switch (limited.counter()) {
                case PLAN_UNITS -> DocumentRefusal.PLAN_UNITS.log(DocumentRefusal.Stage.TEXT_OUTPUT);
                case MARKDOWN_SOURCE_CHARACTERS ->
                    DocumentRefusal.MARKDOWN_SOURCE_CHARACTERS.log(DocumentRefusal.Stage.TEXT_OUTPUT);
                default -> throw new IllegalStateException("Unsupported section counter");
            }
            throw limit(limited.counter(), limited.bound());
        });
    }

    static Failure limit(MarkdownSource.SectionCounter reason, MarkdownSource.SectionBound bound) {
        return switch (reason) {
            case PLAN_UNITS ->
                bound == MarkdownSource.SectionBound.BATCH
                        ? Failure.batch(TextPreparationAllowance.Counter.PLAN_UNITS)
                        : Failure.upstream(new TextFill.Limited(TextLimit.EXPANSION));
            case MARKDOWN_SOURCE_CHARACTERS ->
                bound == MarkdownSource.SectionBound.BATCH
                        ? Failure.batch(TextPreparationAllowance.Counter.MARKDOWN_SOURCE_CHARACTERS)
                        : Failure.upstream(new TextFill.Limited(TextLimit.MARKDOWN_STRUCTURE));
            default -> throw new IllegalStateException("Unsupported section counter");
        };
    }

    static void checkActive(BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean()) throw Failure.upstream(cancelled());
    }

    static TextFill.Cancelled cancelled() {
        MarkdownRefusal.CANCELLED.log(DocumentRefusal.Stage.TEXT_OUTPUT);
        return new TextFill.Cancelled();
    }

    static final class Failure extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final transient TextPreparation outcome;

        private Failure(TextPreparation outcome) {
            super(null, null, false, false);
            this.outcome = outcome;
        }

        static Failure refused(TextFill.Failure failure) {
            if (failure instanceof TextFill.TooLarge)
                DocumentRefusal.OUTPUT_BYTES.log(DocumentRefusal.Stage.TEXT_OUTPUT);
            else DocumentRefusal.INVALID_UNICODE.log(DocumentRefusal.Stage.TEXT_OUTPUT);
            return upstream(failure);
        }

        static Failure upstream(TextFill.Failure failure) {
            return new Failure(new TextPreparation.Refused(failure));
        }

        static Failure batch(TextPreparationAllowance.Counter counter) {
            return new Failure(new TextPreparation.Limited(counter));
        }

        PreparedText.ReportPreparation report() {
            return switch (outcome) {
                case TextPreparation.Limited limited -> new PreparedText.ReportPreparation.Limited(limited.counter());
                case TextPreparation.Refused refused -> new PreparedText.ReportPreparation.Refused(refused.failure());
                case TextPreparation.TemplateMisplaced ignored ->
                    throw new IllegalStateException("Unexpected template placement check during section detachment");
                case TextPreparation.ReportRefused ignored ->
                    throw new IllegalStateException("Unexpected Markdown parse during section detachment");
                case TextPreparation.Ready ignored -> throw new IllegalStateException("Expected refusal");
            };
        }
    }
}
