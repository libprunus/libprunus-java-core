package org.libprunus.document.word.template;

import java.util.List;
import org.libprunus.document.markdown.MarkdownSource;
import org.libprunus.document.template.mapping.ValueConsumption;
import org.libprunus.document.text.output.TextTemplates;
import org.libprunus.document.text.report.FrozenReportSection;

final class WordSections {
    private WordSections() {}

    static List<WordRequest.ReportSection> convert(List<TextTemplates.Sections.WordSection> sections) {
        return sections.stream()
                .map(section -> new WordRequest.ReportSection(
                        section.ordinal(),
                        new FrozenReportSection.Word(
                                section.markdown(),
                                new ValueConsumption(List.of()),
                                new MarkdownSource.SectionCost(
                                        1, section.markdown().length()))))
                .toList();
    }
}
