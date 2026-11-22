package org.libprunus.document.word;

import org.apache.poi.xwpf.usermodel.IRunBody;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.xmlbeans.XmlCursor;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.word.WordParagraphs.Container;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTHyperlink;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTR;

/**
 * Writes runs as XML in front of an anchor run, a direct child of the run holder; the paragraph's own list of runs is
 * not updated and must not be read afterwards.
 */
final class WordRunInsertion implements AutoCloseable {
    private final XWPFParagraph paragraph;
    private final XmlCursor cursor;
    private final Container container;

    WordRunInsertion(XWPFParagraph paragraph, CTR anchor, Container container) {
        this.paragraph = paragraph;
        this.cursor = anchor.newCursor();
        this.container = container;
    }

    XWPFParagraph paragraph() {
        return paragraph;
    }

    /** Null where the anchor is a run of a hyperlink, which Word cannot nest. */
    @Nullable
    CTHyperlink newHyperlink() {
        return container == Container.HYPERLINK
                ? null
                : (CTHyperlink) WordAnchor.insertEmptyBefore(cursor, "hyperlink");
    }

    XWPFRun newRun() {
        return new XWPFRun((CTR) WordAnchor.insertEmptyBefore(cursor, "r"), (IRunBody) paragraph);
    }

    @Override
    public void close() {
        cursor.close();
    }
}
