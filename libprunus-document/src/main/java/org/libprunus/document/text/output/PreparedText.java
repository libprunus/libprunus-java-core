package org.libprunus.document.text.output;

import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.markdown.MarkdownSource;
import org.libprunus.document.template.mapping.ValueConsumption;
import org.libprunus.document.text.preparation.TextPreparationAllowance;
import org.libprunus.document.text.report.FrozenReportSection;

final class PreparedText {
    public enum ReportFormat {
        PLAIN_TEXT,
        MARKDOWN_SOURCE,
        WORD
    }

    public sealed interface ReportPreparation {
        record Ready(FrozenReportSection section) implements ReportPreparation {}

        record Empty(ValueConsumption consumption) implements ReportPreparation {}

        record Refused(TextFill.Failure failure) implements ReportPreparation {}

        record Limited(TextPreparationAllowance.Counter counter) implements ReportPreparation {}
    }

    record Content(TemplateUtf8.Emission output, TemplateUtf8.Emission plain, MarkdownSource.@Nullable Plan plan) {}

    private @Nullable Content content;
    private final ValueConsumption consumption;
    private final int mainUses;
    private final List<Integer> labels;
    private final long units;
    private final long characters;
    private final TemplateUtf8.Size size;
    private final TextLimits limits;
    private final BooleanSupplier stop;
    private final TextPreparationAllowance.MemberBudget member;

    PreparedText(
            Content content,
            ValueConsumption consumption,
            int mainUses,
            List<Integer> labels,
            TextLimits limits,
            TextPreparationAllowance.Ledger ledger) {
        this.content = content;
        this.consumption = consumption;
        this.mainUses = mainUses;
        this.labels = List.copyOf(labels);
        this.limits = limits;
        member = ledger.member();
        stop = ledger.stop();
        units = ledger.units();
        characters = ledger.retainedCharacters();
        size = TemplateUtf8.measure(content.output, limits.maximumOutputBytes());
        TextMarkdownValues.checkActive(stop);
    }

    List<org.libprunus.document.template.TemplateContract.Use> mainPositions() {
        return mainUses == consumption.uses().size()
                ? consumption.positions()
                : new ValueConsumption(consumption.uses().subList(0, mainUses)).positions();
    }

    public ValueConsumption consumption() {
        return consumption;
    }

    public List<Integer> emittedReportLabelOrdinals() {
        return labels;
    }

    public long planUnits() {
        return units;
    }

    public long markdownSourceCharacters() {
        return characters;
    }

    public int outputUtf8Bytes() {
        return size.bytes();
    }

    public TextFill fill() {
        Content held = take();
        try {
            TextMarkdownValues.checkActive(stop);
            return new TextFill.Filled(size.render(held.output, stop));
        } catch (TextMarkdownValues.Failure failure) {
            return ((TextPreparation.Refused) failure.outcome).failure();
        }
    }

    public ReportPreparation takeReportSection(ReportFormat format, TextPreparationAllowance remaining) {
        Objects.requireNonNull(format);
        Objects.requireNonNull(remaining);
        Content held = take();
        var ledger = new TextPreparationAllowance.Ledger(member, remaining, limits.markdownLimits(), stop);
        try {
            TextMarkdownValues.checkActive(stop);
            if (held.plan == null && format != ReportFormat.PLAIN_TEXT) {
                throw new IllegalArgumentException("Markdown layout required");
            }
            if (size.bytes() == 0) return new ReportPreparation.Empty(consumption);
            return switch (format) {
                case PLAIN_TEXT -> freezeText(held.plain, format, ledger);
                case WORD -> freezeText(held.output, format, ledger);
                case MARKDOWN_SOURCE -> {
                    var plan = Objects.requireNonNull(held.plan, "Markdown layout required");
                    yield switch (MarkdownSource.detach(plan, ledger)) {
                        case MarkdownSource.Detachment.Detached detached ->
                            new ReportPreparation.Ready(new FrozenReportSection.Markdown(
                                    detached.section(), consumption, detached.retained()));
                        case MarkdownSource.Detachment.Limited limited ->
                            throw TextMarkdownValues.limit(limited.counter(), limited.bound());
                        case MarkdownSource.Detachment.Cancelled ignored ->
                            new ReportPreparation.Refused(new TextFill.Cancelled());
                    };
                }
            };
        } catch (TextMarkdownValues.Failure failure) {
            return failure.report();
        }
    }

    private ReportPreparation freezeText(
            TemplateUtf8.Emission emission, ReportFormat format, TextPreparationAllowance.Ledger ledger) {
        var measured = format == ReportFormat.WORD ? size : TemplateUtf8.measure(emission, limits.maximumOutputBytes());
        if (measured.bytes() == 0) return new ReportPreparation.Empty(consumption);
        var cost = new MarkdownSource.SectionCost(1, format == ReportFormat.WORD ? measured.characters() : 0);
        TextMarkdownValues.reserve(ledger, cost);
        String text = measured.render(emission, stop);
        return new ReportPreparation.Ready(
                format == ReportFormat.WORD
                        ? new FrozenReportSection.Word(text, consumption, cost)
                        : new FrozenReportSection.Plain(text, consumption, cost));
    }

    synchronized void discard() {
        content = null;
    }

    private synchronized Content take() {
        var held = content;
        if (held == null) throw new IllegalStateException("Text preparation already consumed");
        content = null;
        return held;
    }
}
