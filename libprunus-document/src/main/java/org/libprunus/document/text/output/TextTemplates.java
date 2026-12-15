package org.libprunus.document.text.output;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.DocumentRefusal;
import org.libprunus.document.link.LinkDecision;
import org.libprunus.document.markdown.MarkdownLinkTargets;
import org.libprunus.document.markdown.MarkdownSource;
import org.libprunus.document.rendering.RenderKind;
import org.libprunus.document.template.PlacedField;
import org.libprunus.document.template.RefusedMarker;
import org.libprunus.document.template.TemplateContract;
import org.libprunus.document.template.TemplateContract.FieldDeclaration;
import org.libprunus.document.template.TemplateContract.Preparation;
import org.libprunus.document.template.TemplateContract.TemplateSyntax;
import org.libprunus.document.template.TemplateOutputKind;
import org.libprunus.document.template.TemplatePosition;
import org.libprunus.document.template.TemplateRefusal;
import org.libprunus.document.template.TemplateValues;
import org.libprunus.document.template.mapping.HiddenText;
import org.libprunus.document.template.mapping.TemplateValueMapper;
import org.libprunus.document.template.mapping.TemplateValueMapping;
import org.libprunus.document.template.mapping.ValueUse;
import org.libprunus.document.template.syntax.FieldPlaces;
import org.libprunus.document.template.syntax.TemplateCursor;
import org.libprunus.document.template.syntax.TemplateLimit;
import org.libprunus.document.template.syntax.TemplateNodes;
import org.libprunus.document.template.syntax.TemplateParser;
import org.libprunus.document.template.syntax.TemplatePlacementRefusal;
import org.libprunus.document.template.syntax.TemplateRenderer;
import org.libprunus.document.template.syntax.TemplateSegment;
import org.libprunus.document.template.syntax.TemplateValueMatching;
import org.libprunus.document.template.syntax.ValuePosition;
import org.libprunus.document.text.preparation.TextPreparationAllowance;

public final class TextTemplates {
    private static final TextPreparationAllowance SINGLE =
            TextPreparationAllowance.builder().build();
    private static final BooleanSupplier ACTIVE = () -> false;

    private TextTemplates() {}

    public record Source(String text, TemplateSyntax syntax, TextOutputKind output, LinkDecision links) {
        public Source(String text) {
            this(text, TemplateSyntax.CURRENT, TextOutputKind.PLAIN_TEXT, LinkDecision.ALLOW);
        }
    }

    public record FillRequest(Source source, TemplateValues values, TextLimits limits) {}

    public static TextInspection inspect(
            String template, TextLimits limits, FieldDeclaration declaration, TemplateSyntax syntax) {
        requireGiven(template);
        var result = inspect(new TextTemplate(template, syntax), TextOutputKind.PLAIN_TEXT, limits);
        if (result instanceof TextInspection.Declared declared) {
            var mismatch = PlacedField.mismatch(declaration, declared.fields());
            if (mismatch.isPresent()) {
                var field = mismatch.get();
                var place = field.places().getFirst();
                return new TextInspection.Refused(
                        TemplateRefusal.CONFLICTING_FIELD,
                        new RefusedMarker.Named(field.name()),
                        place.line(),
                        place.column());
            }
        }
        return result;
    }

    public static TextFill fill(FillRequest request) {
        Source source = request.source();
        requireGiven(source.text());
        var template = new TextTemplate(source.text(), source.syntax());
        return ScopedValue.where(MarkdownLinkTargets.POLICY, policy(source))
                .call(() -> finish(prepareFill(template, request.values(), request.limits(), source.output())));
    }

    private static MarkdownLinkTargets.Policy policy(Source source) {
        return new MarkdownLinkTargets.Policy(
                source.output() == TextOutputKind.PLAIN_TEXT ? LinkDecision.ALLOW : source.links(),
                MarkdownLinkTargets.RawHtml.LITERAL);
    }

    public record Appendix(int ordinal, Source source, TemplateContract.Projection projection) {}

    public record Report(List<Appendix> sections, TextLimits limits, TemplateContract.Allowance remaining) {
        public Report {
            sections = List.copyOf(sections);
        }
    }

    public sealed interface Sections {
        record Failed(int ordinal, Object diagnostic) implements Sections {}

        record WordSection(int ordinal, String markdown) {}

        final class Ready implements Sections {
            final List<TextRequest.ReportSection> text = new ArrayList<>();
            final List<WordSection> word = new ArrayList<>();
            final List<TemplateContract.Use> uses = new ArrayList<>();
            final TextPreparationAllowance.MemberBudget member;
            final TextPreparationAllowance allowance;

            Ready(Report report) {
                member = report.limits().newMemberBudget();
                allowance = TextPreparationAllowance.builder()
                        .planUnits(report.remaining().planUnits())
                        .markdownSourceCharacters(report.remaining().markdownCharacters())
                        .build();
            }

            public List<WordSection> word() {
                return List.copyOf(word);
            }

            public List<TemplateContract.Use> combined(List<TemplateContract.Use> main) {
                var all = new ArrayList<>(main);
                all.addAll(uses);
                return List.copyOf(all);
            }
        }
    }

    public static Sections sections(Report report, TemplateOutputKind output, BooleanSupplier cancelled) {
        return ReportSections.freeze(report, output, cancelled);
    }

    public static Preparation<TextFill.Failure> prepare(
            Source source,
            TextLimits limits,
            TemplateContract.Projection input,
            BooleanSupplier cancelled,
            Sections.Ready sections) {
        return ScopedValue.where(MarkdownLinkTargets.POLICY, policy(source)).call(() -> {
            var request = TextRequest.builder()
                    .template(new TextTemplate(source.text(), source.syntax()))
                    .tree(TemplateValueMapper.projection(input))
                    .limits(limits)
                    .output(source.output())
                    .reportSections(sections.text)
                    .cancelled(cancelled)
                    .build();
            return switch (prepare(request, sections.allowance, sections.member)) {
                case TextPreparation.Refused failure -> new Preparation.Refused<>(failure.failure());
                case TextPreparation.Limited limit ->
                    new Preparation.Refused<>(new TextFill.Limited(TextLimit.EXPANSION, limit.repeat()));
                case TextPreparation.TemplateMisplaced _, TextPreparation.ReportRefused _ ->
                    new Preparation.Refused<>(new TextFill.Limited(TextLimit.MARKDOWN_STRUCTURE));
                case TextPreparation.Ready ready -> {
                    var prepared = ready.prepared();
                    var consumption = new TemplateContract.Consumption(
                            sections.combined(prepared.mainPositions()),
                            List.of(),
                            0,
                            0,
                            prepared.planUnits(),
                            0,
                            prepared.markdownSourceCharacters(),
                            prepared.outputUtf8Bytes());
                    yield new Preparation.Ready<TextFill.Failure>(
                            consumption,
                            out -> {
                                var result = prepared.fill();
                                if (result instanceof TextFill.Failure failure) return Optional.of(failure);
                                String text = ((TextFill.Filled) result).text();
                                out.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                                return Optional.empty();
                            },
                            prepared::discard);
                }
            };
        });
    }

    public static TextInspection inspect(String template) {
        requireGiven(template);
        return inspect(new TextTemplate(template, TemplateSyntax.LITERAL_SUFFIX), TextOutputKind.PLAIN_TEXT);
    }

    static TextInspection inspect(TextTemplate template, TextOutputKind output) {
        return inspect(template, output, TextLimits.builder().build());
    }

    private static TextInspection inspect(TextTemplate template, TextOutputKind output, TextLimits limits) {
        requireGiven(template);
        requireGiven(output);
        return switch (TemplateParser.parse(template.source(), template.syntax(), limits.budgets())) {
            case TemplateParser.Parsed.Declared declared -> inspect(template, output, declared, limits);
            case TemplateParser.Parsed.Refused refused -> {
                var refusal = refused.refusal();
                DocumentRefusal.refuse(refusal.reason(), DocumentRefusal.Stage.TEXT_OUTPUT);
                yield new TextInspection.Refused(refusal.reason(), refusal.marker(), refusal.line(), refusal.column());
            }
            case TemplateParser.Parsed.Misplaced misplaced -> {
                var refusal = misplaced.refusal();
                var reason = textPlacement(refusal.reason());
                DocumentRefusal.refuse(reason, DocumentRefusal.Stage.TEXT_OUTPUT);
                yield new TextInspection.Misplaced(reason, refusal.position());
            }
            case TemplateParser.Parsed.Limited limited -> {
                var limit = textLimit(limited.limit());
                DocumentRefusal.refuse(limit, DocumentRefusal.Stage.TEXT_OUTPUT);
                yield new TextInspection.Limited(limit);
            }
        };
    }

    private static TextInspection inspect(
            TextTemplate template, TextOutputKind output, TemplateParser.Parsed.Declared declared, TextLimits limits) {
        if (output == TextOutputKind.MARKDOWN_SOURCE) {
            var ledger = new TextPreparationAllowance.Ledger(
                    limits.newMemberBudget(), SINGLE, limits.markdownLimits(), ACTIVE);
            var analysis = new TextMarkdownValues(
                    ledger, limits, OptionalInt.empty(), HiddenText.DEFAULT, output, null, template.source());
            try {
                analysis.inspect(TemplateNodes.of(template.source(), declared.segments()));
                analysis.inspectPlacement();
            } catch (TextMarkdownValues.Failure failure) {
                var cause = ((TextPreparation.Refused) failure.outcome).failure();
                return cause instanceof TextFill.Misplaced misplaced
                        ? new TextInspection.Misplaced(misplaced.reason(), misplaced.position())
                        : new TextInspection.Limited(TextLimit.MARKDOWN_STRUCTURE);
            }
        }
        FieldPlaces<TemplatePosition> places = new FieldPlaces<>();
        TemplateCursor cursor = new TemplateCursor(template.source());
        for (TemplateSegment segment : declared.segments()) {
            if (segment instanceof TemplateSegment.Marker marker) places.add(marker, cursor.at(marker.start()));
        }
        return new TextInspection.Declared(places.place(declared.fields()));
    }

    public static TextFill fill(String template, TemplateValues values, TextLimits limits) {
        requireGiven(template);
        var prepared = prepareFill(
                new TextTemplate(template, TemplateSyntax.LITERAL_SUFFIX), values, limits, TextOutputKind.PLAIN_TEXT);
        return finish(prepared);
    }

    private static TextFill finish(TextPreparation prepared) {
        return switch (prepared) {
            case TextPreparation.Ready ready -> ready.prepared().fill();
            case TextPreparation.Refused refused -> refused.failure();
            case TextPreparation.Limited ignored -> throw new IllegalStateException("Unexpected batch limit");
            case TextPreparation.TemplateMisplaced ignored ->
                throw new IllegalStateException("Unexpected Markdown layout for plain text");
            case TextPreparation.ReportRefused ignored -> throw new IllegalStateException("Unexpected report section");
        };
    }

    static TextPreparation prepareFill(
            TextTemplate template, TemplateValues values, TextLimits limits, TextOutputKind output) {
        requireGiven(template);
        requireGiven(values);
        requireGiven(limits);
        requireGiven(output);
        try {
            var declared = declaration(template, limits);
            var mismatch = TemplateValueMatching.mismatch(values, declared.fields());
            if (mismatch.isPresent()) {
                DocumentRefusal.refuse(mismatch.get().reason(), DocumentRefusal.Stage.TEXT_OUTPUT);
                return new TextPreparation.Refused(TextFill.Unfilled.of(mismatch.get()));
            }
            var ledger = new TextPreparationAllowance.Ledger(
                    limits.newMemberBudget(), SINGLE, limits.markdownLimits(), ACTIVE);
            var analysis = new TextMarkdownValues(
                    ledger, limits, OptionalInt.empty(), HiddenText.DEFAULT, output, null, template.source());
            TemplateRenderer.expand(TemplateNodes.of(template.source(), declared.segments()), values, analysis);
            return analysis.finish(List.of());
        } catch (TextMarkdownValues.Failure failure) {
            return failure.outcome;
        }
    }

    static TextPreparation prepare(TextRequest request) {
        return prepare(request, SINGLE);
    }

    static TextPreparation prepare(TextRequest request, TextPreparationAllowance allowance) {
        return prepare(request, allowance, request.limits.newMemberBudget());
    }

    static TextPreparation prepare(
            TextRequest request, TextPreparationAllowance allowance, TextPreparationAllowance.MemberBudget member) {
        try {
            TextMarkdownValues.checkActive(request.cancelled);
            var declared = declaration(request.template, request.limits);
            TemplateValueMapping mapping = switch (request.scope) {
                case STRICT -> TemplateValueMapper.map(request.tree, declared.fields());
                case LAYOUT -> TemplateValueMapper.layout(request.tree, declared.fields());
            };
            if (mapping instanceof TemplateValueMapping.Rejected rejected) {
                return new TextPreparation.Refused(TextFill.Unfilled.of(rejected.mismatch()));
            }
            var mapped = (TemplateValueMapping.Mapped) mapping;
            var ledger = new TextPreparationAllowance.Ledger(
                    member, allowance, request.limits.markdownLimits(), request.cancelled);
            var analysis = new TextMarkdownValues(
                    ledger,
                    request.limits,
                    request.sectionOrdinal,
                    request.hiddenText,
                    request.output,
                    mapped,
                    request.template.source());
            TemplateRenderer.expand(
                    TemplateNodes.of(request.template.source(), declared.segments()), mapped.values(), analysis);
            return analysis.finish(request.sections);
        } catch (TextMarkdownValues.Failure failure) {
            return failure.outcome;
        }
    }

    private static TemplateParser.Parsed.Declared declaration(TextTemplate template, TextLimits limits) {
        return switch (TemplateParser.parse(template.source(), template.syntax(), limits.budgets())) {
            case TemplateParser.Parsed.Declared declared -> declared;
            case TemplateParser.Parsed.Limited limited -> {
                var limit = textLimit(limited.limit());
                DocumentRefusal.refuse(limit, DocumentRefusal.Stage.TEXT_OUTPUT);
                throw TextMarkdownValues.Failure.upstream(new TextFill.Limited(limit));
            }
            case TemplateParser.Parsed.Misplaced result -> {
                var refusal = result.refusal();
                var reason = textPlacement(refusal.reason());
                DocumentRefusal.refuse(reason, DocumentRefusal.Stage.TEXT_OUTPUT);
                throw TextMarkdownValues.Failure.upstream(new TextFill.Misplaced(reason, refusal.position()));
            }
            case TemplateParser.Parsed.Refused result -> {
                var refusal = result.refusal();
                DocumentRefusal.refuse(refusal.reason(), DocumentRefusal.Stage.TEXT_OUTPUT);
                throw TextMarkdownValues.Failure.upstream(
                        new TextFill.Refused(refusal.reason(), refusal.marker(), refusal.line(), refusal.column()));
            }
        };
    }

    private static TextLimit textLimit(TemplateLimit limit) {
        return switch (limit) {
            case TEMPLATE_CHARACTERS -> TextLimit.TEMPLATE_CHARACTERS;
            case TEMPLATE_STRUCTURE -> TextLimit.TEMPLATE_STRUCTURE;
        };
    }

    private static TextPlacementRefusal textPlacement(TemplatePlacementRefusal reason) {
        return switch (reason) {
            case MULTIPLE_LIST_MARKERS -> TextPlacementRefusal.MULTIPLE_LIST_MARKERS;
            case OVERLAPPING_PROTOTYPES -> TextPlacementRefusal.OVERLAPPING_PROTOTYPES;
        };
    }

    sealed interface ReportField {
        record Visible(
                String label,
                ValuePosition position,
                RenderKind kind,
                String text,
                Optional<ValuePosition> governingIntent)
                implements ReportField {
            public Visible {
                Objects.requireNonNull(label);
                Objects.requireNonNull(position);
                Objects.requireNonNull(kind);
                Objects.requireNonNull(text);
                Objects.requireNonNull(governingIntent);
            }
        }

        record Hidden(String label) implements ReportField {
            public Hidden {
                Objects.requireNonNull(label);
            }
        }

        record RepeatCount(ValuePosition position) implements ReportField {
            public RepeatCount {
                Objects.requireNonNull(position);
            }
        }
    }

    static TextPreparation prepareReportFields(
            int sectionOrdinal,
            List<ReportField> fields,
            HiddenText hiddenText,
            TextLimits limits,
            BooleanSupplier cancelled,
            TextPreparationAllowance allowance,
            TextPreparationAllowance.MemberBudget member) {
        TextRequest.validateOrdinal(sectionOrdinal);
        var ledger = new TextPreparationAllowance.Ledger(member, allowance, limits.markdownLimits(), cancelled);
        var analysis = new TextMarkdownValues(
                ledger, limits, OptionalInt.of(sectionOrdinal), hiddenText, TextOutputKind.MARKDOWN_SOURCE, null, "");
        try {
            var report = new Fields(analysis);
            for (int index = 0; index < fields.size(); index++) {
                analysis.unit();
                switch (fields.get(index)) {
                    case ReportField.Visible field -> {
                        report.label(index, field.label());
                        analysis.use(field.position(), ValueUse.INSERTED);
                        field.governingIntent().ifPresent(at -> analysis.use(at, ValueUse.EFFECTIVE_INTENT));
                        report.block(field.text(), field.kind(), Optional.of(field.position()));
                    }
                    case ReportField.Hidden field -> {
                        report.label(index, field.label());
                        report.block(hiddenText.literal(), RenderKind.TEXT, Optional.empty());
                    }
                    case ReportField.RepeatCount field -> analysis.repeat(field.position());
                }
            }
            return report.finish();
        } catch (TextMarkdownValues.Failure failure) {
            return failure.outcome;
        }
    }

    private record Block(String original, int sourceStart, int firstLine, Optional<ValuePosition> position) {}

    private static final class Fields {
        private final TextMarkdownValues analysis;
        private final List<MarkdownSource.BlockInput> blocks = new ArrayList<>();
        private final List<Block> coordinates = new ArrayList<>();
        private final List<Integer> labels = new ArrayList<>();
        private int nextLine = 1;

        Fields(TextMarkdownValues analysis) {
            this.analysis = analysis;
        }

        void label(int index, String label) {
            // The delimiter is part of the disclosed label block and has its own retained copy.
            String labelBlock = label + ": ";
            TextMarkdownValues.reserve(analysis.ledger, new MarkdownSource.SectionCost(1, labelBlock.length()));
            block(labelBlock, RenderKind.TEXT, Optional.empty());
            labels.add(index);
        }

        void block(String source, RenderKind kind, Optional<ValuePosition> at) {
            if (source.isEmpty()) return;
            analysis.unit();
            switch (kind) {
                case TEXT -> {
                    blocks.add(new MarkdownSource.BlockInput.Literal(source));
                    analysis.plain.add(source);
                }
                case MARKDOWN -> {
                    var tree = analysis.parse(source, at);
                    blocks.add(new MarkdownSource.BlockInput.Parsed(tree));
                    analysis.plain.add(tree);
                }
                default -> throw new AssertionError(kind);
            }
            coordinates.add(new Block(
                    source, kind == RenderKind.MARKDOWN && source.startsWith("\uFEFF") ? 1 : 0, nextLine, at));
            nextLine += new TemplateCursor(source).at(source.length()).line() + 1;
        }

        TextPreparation finish() {
            var result = MarkdownSource.planBlocks(blocks, analysis.ledger);
            if (result instanceof MarkdownSource.Result.Misplaced misplaced) {
                var block = coordinates.get(misplaced.ordinal());
                var local = new TemplateCursor(block.original).at(block.sourceStart + misplaced.localOffset());
                var at = new TemplatePosition(block.firstLine + local.line() - 1, local.column());
                throw analysis.misplaced(at, block.position);
            }
            var plan = analysis.accepted(result);
            var plainBlocks = List.copyOf(analysis.plain);
            TemplateUtf8.Emission plain = fragments -> {
                boolean emitted = false;
                for (var block : plainBlocks) {
                    var separated = new BlockFragments(fragments, emitted);
                    TextMarkdownValues.replay(block, separated);
                    emitted |= separated.emitted;
                }
            };
            return analysis.prepared(
                    new PreparedText.Content(fragments -> MarkdownSource.append(plan, fragments), plain, plan), labels);
        }
    }

    private static final class BlockFragments implements java.util.function.Consumer<String> {
        final java.util.function.Consumer<String> fragments;
        final boolean separated;
        boolean emitted;

        BlockFragments(java.util.function.Consumer<String> fragments, boolean separated) {
            this.fragments = fragments;
            this.separated = separated;
        }

        @Override
        public void accept(String value) {
            if (value.isEmpty()) return;
            if (!emitted && separated) fragments.accept("\n\n");
            emitted = true;
            fragments.accept(value);
        }
    }

    private static void requireGiven(@Nullable Object argument) {
        if (argument == null) throw new IllegalArgumentException("Every argument is required");
    }
}
