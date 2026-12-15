package org.libprunus.document.text.output;

import java.util.function.BooleanSupplier;
import org.libprunus.document.markdown.MarkdownLinkTargets;
import org.libprunus.document.template.TemplateOutputKind;
import org.libprunus.document.template.mapping.TemplateValueMapper;
import org.libprunus.document.text.output.TextTemplates.Report;
import org.libprunus.document.text.output.TextTemplates.Sections;
import org.libprunus.document.text.report.FrozenReportSection;

final class ReportSections {
    private ReportSections() {}

    static Sections freeze(Report report, TemplateOutputKind output, BooleanSupplier cancelled) {
        var sections = new Sections.Ready(report);
        var format = switch (output) {
            case MARKDOWN -> PreparedText.ReportFormat.MARKDOWN_SOURCE;
            case PLAIN_TEXT -> PreparedText.ReportFormat.PLAIN_TEXT;
            case WORD -> PreparedText.ReportFormat.WORD;
        };
        int previous = -1;
        for (var appendix : report.sections()) {
            int ordinal = appendix.ordinal();
            if (ordinal <= previous) throw new IllegalArgumentException("Invalid report section order");
            previous = ordinal;
            var source = appendix.source();
            var policy = new MarkdownLinkTargets.Policy(
                    source.links(),
                    output == TemplateOutputKind.WORD
                            ? MarkdownLinkTargets.RawHtml.OMIT
                            : MarkdownLinkTargets.RawHtml.LITERAL);
            var request = TextRequest.layout()
                    .template(new TextTemplate(source.text(), source.syntax()))
                    .tree(TemplateValueMapper.projection(appendix.projection()))
                    .limits(report.limits())
                    .cancelled(cancelled)
                    .reportSectionOrdinal(ordinal)
                    .build();
            var prepared = ScopedValue.where(MarkdownLinkTargets.POLICY, policy)
                    .call(() -> TextTemplates.prepare(request, sections.allowance, sections.member));
            if (!(prepared instanceof TextPreparation.Ready ready)) {
                return new Sections.Failed(
                        ordinal,
                        switch (prepared) {
                            case TextPreparation.Refused refusal -> refusal.failure();
                            case TextPreparation.ReportRefused failure -> failure.refusal();
                            case TextPreparation.Limited limited -> limited;
                            case TextPreparation.TemplateMisplaced ignored -> TextPlacementRefusal.MARKDOWN_POSITION;
                            case TextPreparation.Ready ignored -> throw new IllegalStateException();
                        });
            }
            var detached = ready.prepared().takeReportSection(format, sections.allowance);
            switch (detached) {
                case PreparedText.ReportPreparation.Empty skipped -> {
                    var uses = skipped.consumption().positions();
                    sections.uses.addAll(uses);
                }
                case PreparedText.ReportPreparation.Ready frozen -> {
                    var content = frozen.section();
                    sections.uses.addAll(content.consumption().positions());
                    if (content instanceof FrozenReportSection.Word word) {
                        sections.word.add(new Sections.WordSection(ordinal, word.source()));
                    } else {
                        sections.text.add(new TextRequest.ReportSection(ordinal, content));
                    }
                }
                case PreparedText.ReportPreparation.Limited failure -> {
                    return new Sections.Failed(ordinal, failure.counter());
                }
                case PreparedText.ReportPreparation.Refused failure -> {
                    return new Sections.Failed(ordinal, failure.failure());
                }
            }
        }
        return sections;
    }
}
