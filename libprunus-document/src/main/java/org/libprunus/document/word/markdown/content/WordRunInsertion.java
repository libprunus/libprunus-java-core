package org.libprunus.document.word.markdown.content;

import org.apache.poi.xwpf.usermodel.IRunBody;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.xmlbeans.XmlCursor;
import org.libprunus.document.word.structure.content.WordAnchor;
import org.libprunus.document.word.structure.content.WordParagraphs.Container;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTHyperlink;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTR;

/**
 * Writes runs as XML in front of an anchor run, a direct child of the run holder; the paragraph's own list of runs is
 * not updated and must not be read afterwards.
 */
public final class WordRunInsertion implements AutoCloseable {
    private final XWPFParagraph paragraph;
    private final XmlCursor cursor;
    private final Container container;

    public WordRunInsertion(XWPFParagraph paragraph, CTR anchor, Container container) {
        this.paragraph = paragraph;
        this.cursor = anchor.newCursor();
        this.container = container;
    }

    XWPFParagraph paragraph() {
        return paragraph;
    }

    boolean insideTemplateLink() {
        return container == Container.HYPERLINK;
    }

    CTHyperlink newHyperlink() {
        return (CTHyperlink) WordAnchor.insertEmptyBefore(cursor, "hyperlink");
    }

    public XWPFRun newRun() {
        return new XWPFRun((CTR) WordAnchor.insertEmptyBefore(cursor, "r"), (IRunBody) paragraph);
    }

    @Override
    public void close() {
        cursor.close();
    }
}
