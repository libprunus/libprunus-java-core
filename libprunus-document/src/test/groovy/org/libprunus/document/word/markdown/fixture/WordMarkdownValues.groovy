package org.libprunus.document.word.markdown.fixture

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.libprunus.document.markdown.MarkdownBudget
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.inspection.WordLimits
import org.libprunus.document.word.markdown.content.MarkdownValues
import org.libprunus.document.word.structure.content.WordIdentities

final class WordMarkdownValues {
    private WordMarkdownValues() {}

    static MarkdownValues of(XWPFDocument document, WordLimits limits = WordLimitsBuilder.limits()) {
        new MarkdownValues(
                document,
                limits,
                new WordIdentities(document),
                MarkdownBudget.forWord(limits.effectiveMarkdownLimits(), { false }))
    }
}
