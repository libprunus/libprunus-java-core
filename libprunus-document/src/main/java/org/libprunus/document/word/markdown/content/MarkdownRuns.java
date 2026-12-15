package org.libprunus.document.word.markdown.content;

import org.apache.poi.xwpf.usermodel.XWPFParagraph;

sealed interface MarkdownRuns {
    XWPFParagraph paragraph();

    record Appending(XWPFParagraph paragraph) implements MarkdownRuns {}

    record Inserting(WordRunInsertion insertion) implements MarkdownRuns {
        @Override
        public XWPFParagraph paragraph() {
            return insertion.paragraph();
        }
    }
}
