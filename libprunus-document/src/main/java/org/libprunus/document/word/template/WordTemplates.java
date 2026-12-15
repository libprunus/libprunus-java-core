package org.libprunus.document.word.template;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.markdown.MarkdownBudget;
import org.libprunus.document.markdown.MarkdownLinkTargets;
import org.libprunus.document.template.PlacedField;
import org.libprunus.document.template.RefusedMarker;
import org.libprunus.document.template.TemplateContract;
import org.libprunus.document.template.TemplateContract.FieldDeclaration;
import org.libprunus.document.template.TemplateContract.Preparation;
import org.libprunus.document.template.TemplateContract.TemplateSyntax;
import org.libprunus.document.template.TemplateRefusal;
import org.libprunus.document.template.TemplateValueMismatch;
import org.libprunus.document.template.TemplateValues;
import org.libprunus.document.template.mapping.HiddenText;
import org.libprunus.document.template.mapping.TemplateValueMapper;
import org.libprunus.document.template.mapping.TemplateValueMapping;
import org.libprunus.document.template.mapping.ValueTree;
import org.libprunus.document.template.syntax.TemplateValueMatching;
import org.libprunus.document.text.output.TextTemplates;
import org.libprunus.document.text.preparation.TextPreparationAllowance;
import org.libprunus.document.text.preparation.TextPreparationAllowance.MemberBudget;
import org.libprunus.document.text.report.ReportMarkdownRefusal;
import org.libprunus.document.word.inspection.ExternalRelationships;
import org.libprunus.document.word.inspection.WordInspection;
import org.libprunus.document.word.inspection.WordLimits;
import org.libprunus.document.word.inspection.WordRejection;
import org.libprunus.document.word.markdown.content.MarkdownValue;
import org.libprunus.document.word.markdown.content.ParsedMarkdown;
import org.libprunus.document.word.packagefile.WordExpansionBudget;
import org.libprunus.document.word.packagefile.WordPackage;
import org.libprunus.document.word.packagefile.WordPolicy;
import org.libprunus.document.word.packagefile.WordSpool;
import org.libprunus.document.word.structure.content.WordCharacters;
import org.libprunus.document.word.template.WordPreparationAllowance.Bound;
import org.libprunus.document.word.template.WordPreparationAllowance.Counter;
import org.libprunus.document.word.value.WordValueRefusal;

public final class WordTemplates {
    private WordTemplates() {}

    public static WordInspection inspect(
            InputStream template, WordLimits limits, FieldDeclaration declaration, TemplateSyntax syntax)
            throws IOException {
        var result = WordTemplateInspection.inspect(new WordTemplate(template, syntax), limits, true);
        if (result instanceof WordInspection.Declared declared) {
            var mismatch = PlacedField.mismatch(declaration, declared.fields());
            if (mismatch.isPresent()) {
                var field = mismatch.get();
                return new WordInspection.Refused(
                        TemplateRefusal.CONFLICTING_FIELD,
                        new RefusedMarker.Named(field.name()),
                        field.places().getFirst());
            }
        }
        return result;
    }

    public static WordInspection inspect(InputStream template, WordLimits limits) throws IOException {
        return inspect(new WordTemplate(template, TemplateSyntax.LITERAL_SUFFIX), limits);
    }

    static WordInspection inspect(WordTemplate template, WordLimits limits) throws IOException {
        return WordTemplateInspection.inspect(template, limits, false);
    }

    public static WordFill fill(InputStream template, TemplateValues values, WordLimits limits, OutputStream out)
            throws IOException {
        var source = new WordTemplate(template, TemplateSyntax.LITERAL_SUFFIX);
        return write(prepare(source, values, limits, WordPolicy.DEFAULT, null), out);
    }

    static WordFill fill(WordRequest request, OutputStream out) throws IOException {
        return write(prepare(request), out);
    }

    private static WordFill write(WordPreparation preparation, OutputStream out) throws IOException {
        return switch (preparation) {
            case WordPreparation.Refused refused -> refused.failure();
            case WordPreparation.Limited ignored -> throw new IllegalStateException("Unexpected batch limit");
            case WordPreparation.Ready ready -> {
                try (PreparedWord prepared = ready.prepared()) {
                    yield prepared.write(out);
                }
            }
        };
    }

    public record Source(
            InputStream content,
            TemplateSyntax syntax,
            WordLimits limits,
            java.util.function.Predicate<String> relationships) {}

    private static WordPolicy policy(Source source) {
        return new WordPolicy(
                new ExternalRelationships(List.of()),
                type -> WordPolicy.isHyperlink(type) || source.relationships().test(type));
    }

    public static WordFill fill(Source source, TemplateValues values, OutputStream target) throws IOException {
        var template = new WordTemplate(source.content(), source.syntax());
        return ScopedValue.where(MarkdownLinkTargets.POLICY, policy(source.limits()))
                .call(() -> write(prepare(template, values, source.limits(), policy(source), null), target));
    }

    private static MarkdownLinkTargets.Policy policy(WordLimits limits) {
        return new MarkdownLinkTargets.Policy(limits.links(), MarkdownLinkTargets.RawHtml.OMIT);
    }

    public static Preparation<WordFill.Failure> prepare(
            Source source,
            TemplateContract.Projection values,
            BooleanSupplier cancelled,
            TextTemplates.Sections.Ready sections,
            TemplateContract.Allowance remaining)
            throws IOException {
        var links = policy(source.limits());
        return ScopedValue.where(MarkdownLinkTargets.POLICY, links).call(() -> {
            var request = WordRequest.builder()
                    .template(new WordTemplate(source.content(), source.syntax()))
                    .limits(source.limits())
                    .policy(policy(source))
                    .tree(TemplateValueMapper.projection(values))
                    .reportSections(WordSections.convert(sections.word()))
                    .cancelled(cancelled)
                    .build();
            var allowance = WordPreparationAllowance.builder()
                    .templateBytes(remaining.templateBytes())
                    .expandedInputBytes(remaining.expandedBytes())
                    .planUnits(remaining.planUnits())
                    .plannedXmlUtf8Bytes(remaining.xmlBytes())
                    .markdownSourceCharacters(remaining.markdownCharacters())
                    .build();
            return switch (prepare(request, allowance)) {
                case WordPreparation.Refused failure -> new Preparation.Refused<>(failure.failure());
                case WordPreparation.Limited limit ->
                    new Preparation.Refused<>(new WordFill.ExpansionLimit(limit.repeat()));
                case WordPreparation.Ready ready -> {
                    var prepared = ready.prepared();
                    var retained = prepared.retention();
                    var consumption = new TemplateContract.Consumption(
                            sections.combined(prepared.consumption().positions()),
                            prepared.externalRelationships().types(),
                            retained.templateBytes(),
                            retained.expandedInputBytes(),
                            retained.planUnits(),
                            retained.plannedXmlUtf8Bytes(),
                            retained.markdownSourceCharacters(),
                            0);
                    yield new Preparation.Ready<WordFill.Failure>(
                            consumption,
                            out -> {
                                var result = ScopedValue.where(MarkdownLinkTargets.POLICY, links)
                                        .call(() -> prepared.write(out));
                                return result instanceof WordFill.Failure failure
                                        ? Optional.of(failure)
                                        : Optional.empty();
                            },
                            prepared::close);
                }
            };
        });
    }

    private sealed interface Input {
        record Direct(TemplateValues values) implements Input {}

        record Projected(ValueTree tree) implements Input {}
    }

    private record Settings(
            WordTemplate template,
            Input input,
            WordLimits limits,
            WordPolicy policy,
            HiddenText hidden,
            List<WordRequest.ReportSection> sections,
            BooleanSupplier stop) {}

    static WordPreparation prepare(WordRequest request) throws IOException {
        return prepareRequest(request, null, newMemberBudget(request.limits));
    }

    static WordPreparation prepare(WordRequest request, WordPreparationAllowance allowance) throws IOException {
        return prepare(request, allowance, newMemberBudget(request.limits));
    }

    static WordPreparation prepare(WordRequest request, WordPreparationAllowance allowance, MemberBudget member)
            throws IOException {
        return prepareRequest(request, Objects.requireNonNull(allowance), Objects.requireNonNull(member));
    }

    private static WordPreparation prepareRequest(
            WordRequest request, @Nullable WordPreparationAllowance allowance, MemberBudget member) throws IOException {
        var settings = new Settings(
                request.template,
                new Input.Projected(request.tree),
                request.limits,
                request.policy,
                request.hiddenText,
                request.sections,
                request.cancelled);
        return prepare(settings, new Bounds(request.limits, allowance, member));
    }

    static WordPreparation prepare(
            InputStream template,
            TemplateValues values,
            WordLimits limits,
            WordPolicy policy,
            @Nullable WordPreparationAllowance allowance)
            throws IOException {
        return prepare(new WordTemplate(template, TemplateSyntax.SCALAR_LIST), values, limits, policy, allowance);
    }

    private static WordPreparation prepare(
            WordTemplate template,
            TemplateValues values,
            WordLimits limits,
            WordPolicy policy,
            @Nullable WordPreparationAllowance allowance)
            throws IOException {
        var settings = new Settings(
                template,
                new Input.Direct(values),
                limits,
                policy,
                HiddenText.DEFAULT,
                List.of(),
                () -> Thread.currentThread().isInterrupted());
        return prepare(settings, new Bounds(limits, allowance, newMemberBudget(limits)));
    }

    private static MemberBudget newMemberBudget(WordLimits limits) {
        return MemberBudget.create(limits.effectiveMarkdownLimits(), limits.maximumExpansionUnits());
    }

    private record Bounds(WordLimits limits, @Nullable WordPreparationAllowance allowance, MemberBudget member)
            implements MarkdownBudget.MemberWork {
        long individual(Counter counter) {
            return switch (counter) {
                case TEMPLATE_BYTES -> limits.maximumTemplateBytes();
                case EXPANDED_INPUT_BYTES -> limits.maximumExpandedBytes();
                case PLAN_UNITS ->
                    Math.min(
                            limits.maximumExpansionUnits(),
                            member.remaining(TextPreparationAllowance.Counter.PLAN_UNITS));
                case PLANNED_XML_UTF8_BYTES -> limits.maximumExpansionUtf8Bytes();
                case MARKDOWN_SOURCE_CHARACTERS ->
                    member.remaining(TextPreparationAllowance.Counter.MARKDOWN_SOURCE_CHARACTERS);
            };
        }

        long batch(Counter counter) {
            return allowance == null ? Long.MAX_VALUE : allowance.remaining(counter);
        }

        long effective(Counter counter) {
            return Math.min(individual(counter), batch(counter));
        }

        WordPreparation limited(Counter counter, WordFill.Failure fallback) {
            if (allowance == null) return new WordPreparation.Refused(fallback);
            Bound bound = Bound.binding(batch(counter), individual(counter));
            return fallback instanceof WordFill.ExpansionLimit limit
                    ? new WordPreparation.Limited(counter, bound, limit.repeat())
                    : new WordPreparation.Limited(counter, bound);
        }

        @Override
        public long remaining(MarkdownBudget.Work counter) {
            return switch (counter) {
                case SOURCE_CHARACTERS -> member.remaining(TextPreparationAllowance.Counter.MARKDOWN_SOURCE_CHARACTERS);
                case TABLE_CELLS -> member.remainingTableCells();
            };
        }

        @Override
        public void charge(MarkdownBudget.Work counter, long amount) {
            switch (counter) {
                case SOURCE_CHARACTERS ->
                    member.charge(TextPreparationAllowance.Counter.MARKDOWN_SOURCE_CHARACTERS, amount);
                case TABLE_CELLS -> member.chargeTableCells(amount);
            }
        }
    }

    private static WordPreparation prepare(Settings settings, Bounds bounds) throws IOException {
        if (settings.stop().getAsBoolean()) return cancelled();
        var copyBounds = new WordSpool.Bounds(
                bounds.effective(Counter.TEMPLATE_BYTES), bounds.effective(Counter.EXPANDED_INPUT_BYTES));
        var spool = WordSpool.copyOf(
                settings.template().content(),
                copyBounds,
                settings.limits(),
                PackageAccess.READ_WRITE,
                settings.policy(),
                settings.stop());
        WordPreparation result;
        try {
            result = switch (spool.content()) {
                case WordSpool.Content.Cancelled ignored -> cancelled();
                case WordSpool.Content.Rejected rejected -> {
                    var failure = new WordFill.Rejected(rejected.reason());
                    yield switch (rejected.reason()) {
                        case TOO_LARGE -> bounds.limited(Counter.TEMPLATE_BYTES, failure);
                        case UNPACKED_TOO_LARGE -> bounds.limited(Counter.EXPANDED_INPUT_BYTES, failure);
                        default -> new WordPreparation.Refused(failure);
                    };
                }
                case WordSpool.Content.Accepted accepted -> prepareChecked(spool, accepted, settings, bounds);
            };
        } catch (IOException | RuntimeException | Error failure) {
            try {
                spool.close();
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
        if (!(result instanceof WordPreparation.Ready)) spool.close();
        return result;
    }

    private record Candidate(
            WordSpool spool,
            WordSpool.Content.Accepted accepted,
            XWPFDocument document,
            WordAnalysis.Analyzed analysis) {}

    private static WordPreparation prepareChecked(
            WordSpool spool, WordSpool.Content.Accepted accepted, Settings settings, Bounds bounds) throws IOException {
        if (settings.stop().getAsBoolean()) return cancelled();
        var opened = WordPackage.open(accepted.wordPackage());
        if (opened.isEmpty())
            return new WordPreparation.Refused(new WordFill.Rejected(WordRejection.NOT_A_WORD_DOCUMENT));
        var document = opened.get();
        return switch (WordAnalysis.of(
                document, settings.template().syntax(), settings.limits().maximumMarkers())) {
            case WordAnalysis.MarkerLimit ignored ->
                new WordPreparation.Refused(new WordFill.Rejected(WordRejection.TOO_COMPLEX));
            case WordAnalysis.Refused(var refusal, var location) ->
                new WordPreparation.Refused(new WordFill.Refused(refusal.reason(), refusal.marker(), location));
            case WordAnalysis.Misplaced misplaced ->
                new WordPreparation.Refused(new WordFill.Misplaced(misplaced.reason(), misplaced.location()));
            case WordAnalysis.Analyzed analyzed -> {
                if (settings.stop().getAsBoolean()) yield cancelled();
                var candidate = new Candidate(spool, accepted, document, analyzed);
                yield switch (settings.input()) {
                    case Input.Direct direct -> {
                        var mismatch = TemplateValueMatching.mismatch(direct.values(), analyzed.fields());
                        yield mismatch.isPresent()
                                ? refused(mismatch.get())
                                : plan(candidate, direct.values(), null, settings, bounds);
                    }
                    case Input.Projected projected ->
                        switch (TemplateValueMapper.map(projected.tree(), analyzed.fields())) {
                            case TemplateValueMapping.Rejected rejected -> refused(rejected.mismatch());
                            case TemplateValueMapping.Mapped mapped ->
                                plan(candidate, mapped.values(), mapped, settings, bounds);
                        };
                };
            }
        };
    }

    private static WordPreparation plan(
            Candidate candidate,
            TemplateValues values,
            TemplateValueMapping.@Nullable Mapped mapping,
            Settings settings,
            Bounds bounds) {
        var analysis = candidate.analysis();
        var overItemLimit = WordValues.partOverItemLimit(
                analysis.parts(), values, settings.limits().maximumItems());
        if (overItemLimit.isPresent()) {
            return new WordPreparation.Refused(WordFill.Unfilled.overLimit(overItemLimit.get()));
        }
        var budget = new WordExpansionBudget(
                bounds.effective(Counter.PLAN_UNITS), bounds.effective(Counter.PLANNED_XML_UTF8_BYTES));
        var parser = MarkdownBudget.forWord(settings.limits().effectiveMarkdownLimits(), settings.stop());
        parser.constrainRetainedSourceCharacters(bounds.batch(Counter.MARKDOWN_SOURCE_CHARACTERS));
        parser.memberWork(bounds);
        var preparer = new WordValues.Preparer(
                candidate.document(), settings.limits(), parser, settings.hidden(), settings.stop());
        var repeats = new WordRepeatPlan(analysis, budget, mapping);
        try {
            return switch (preparer.prepare(analysis.fields(), values, budget)) {
                case WordValues.SourceLimited ignored -> sourceLimited();
                case WordValues.Cancelled ignored -> cancelled();
                case WordValues.Unready unready ->
                    new WordPreparation.Refused(WordFill.Unfilled.at(unready.reason(), unready.position()));
                case WordValues.Ready ready -> {
                    var inStory = WordFilling.firstFootnoteOutsideBody(analysis, ready);
                    if (inStory.isPresent())
                        yield new WordPreparation.Refused(
                                WordFill.Unfilled.at(WordValueRefusal.FOOTNOTES_OUTSIDE_BODY, inStory.get()));
                    var misplaced = repeats.preflight(
                            analysis, ready, values, settings.hidden().literal(), settings.stop());
                    if (misplaced.isPresent()) yield new WordPreparation.Refused(misplaced.get());
                    List<ParsedMarkdown> sections = new ArrayList<>();
                    for (var section : settings.sections()) {
                        if (settings.stop().getAsBoolean()) yield cancelled();
                        var failure = appendSection(section, preparer, budget, sections);
                        if (failure != null) yield failure;
                    }
                    if (settings.stop().getAsBoolean()) yield cancelled();
                    var accepted = candidate.accepted();
                    var retention = new PreparedWord.Retention(
                            accepted.templateBytes(),
                            accepted.expandedBytes(),
                            budget.units(),
                            budget.bytes(),
                            parser.retainedSourceCharacters());
                    var plan = new PreparedWord.Plan(
                            candidate.document(), analysis, ready, repeats.layout(), sections, settings.stop());
                    yield new WordPreparation.Ready(new PreparedWord(
                            candidate.spool(),
                            plan,
                            accepted.externalRelationships(),
                            retention,
                            repeats.consumption()));
                }
            };
        } catch (WordExpansionBudget.Exceeded exhausted) {
            Counter counter = switch (exhausted.counter()) {
                case UNITS -> Counter.PLAN_UNITS;
                case XML_BYTES -> Counter.PLANNED_XML_UTF8_BYTES;
            };
            var at = repeats.repeat().or(() -> preparer.repeat(analysis.parts()));
            return bounds.limited(counter, new WordFill.ExpansionLimit(at));
        } finally {
            bounds.member().charge(TextPreparationAllowance.Counter.PLAN_UNITS, budget.units());
        }
    }

    private static @Nullable WordPreparation appendSection(
            WordRequest.ReportSection section,
            WordValues.Preparer preparer,
            WordExpansionBudget budget,
            List<ParsedMarkdown> sections) {
        var content = section.content();
        if (!WordCharacters.isStorable(content.source())) {
            return new WordPreparation.Refused(new WordFill.Unfilled(WordValueRefusal.UNSTORABLE_CHARACTER, ""));
        }
        budget.charge(new WordExpansionBudget.Cost(1, 0), 1);
        var parsed = preparer.markdown().parseReport(content.source());
        return switch (parsed.value()) {
            case MarkdownValue.SourceLimited ignored -> sourceLimited();
            case MarkdownValue.Cancelled ignored -> cancelled();
            case MarkdownValue.Refused ignored -> {
                var refusal = new ReportMarkdownRefusal(
                        parsed.refusal().orElseThrow(), section.sectionOrdinal(), Optional.empty());
                yield new WordPreparation.Refused(WordFill.Unfilled.inReport(refusal));
            }
            case MarkdownValue.Parsed prepared -> {
                prepared.markdown().charge(budget, null);
                sections.add(prepared.markdown());
                yield null;
            }
        };
    }

    private static WordPreparation cancelled() {
        return new WordPreparation.Refused(new WordFill.Cancelled());
    }

    private static WordPreparation sourceLimited() {
        return new WordPreparation.Limited(Counter.MARKDOWN_SOURCE_CHARACTERS, Bound.BATCH);
    }

    private static WordPreparation refused(TemplateValueMatching.Mismatch mismatch) {
        var reason = refusalOf(mismatch.reason());
        return new WordPreparation.Refused(WordFill.Unfilled.from(reason, mismatch));
    }

    private static WordValueRefusal refusalOf(TemplateValueMismatch mismatch) {
        return WordValueRefusal.valueOf(mismatch.name());
    }
}
