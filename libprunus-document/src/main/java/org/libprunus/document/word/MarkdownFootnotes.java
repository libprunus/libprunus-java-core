package org.libprunus.document.word;

import java.math.BigInteger;
import java.util.Map;
import java.util.Objects;
import org.apache.poi.xwpf.usermodel.XWPFFootnote;
import org.commonmark.ext.footnotes.FootnoteDefinition;

final class MarkdownFootnotes {
    private final MarkdownValues markdownValues;
    private final Map<String, FootnoteDefinition> referenced;

    MarkdownFootnotes(MarkdownValues markdownValues, Map<String, FootnoteDefinition> referenced) {
        this.markdownValues = markdownValues;
        this.referenced = referenced;
    }

    BigInteger write(String label) {
        FootnoteDefinition definition = Objects.requireNonNull(referenced.get(label));
        XWPFFootnote footnote = markdownValues.footnotes().create();
        MarkdownSink.Footnote sink = new MarkdownSink.Footnote(footnote, markdownValues.styles());
        new MarkdownBlocks(markdownValues, sink, new MarkdownNotes.Inside())
                .withBaseStyle(markdownValues.styles().id(MarkdownStyle.FOOTNOTE_TEXT))
                .render(definition);
        sink.finish();
        return footnote.getId();
    }
}
