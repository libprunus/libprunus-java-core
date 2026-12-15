package org.libprunus.document.word.markdown.content;

import org.apache.poi.xwpf.usermodel.IBody;
import org.apache.poi.xwpf.usermodel.XWPFHeaderFooter;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlObject;
import org.libprunus.document.word.structure.content.WordAnchor;
import org.libprunus.document.word.structure.content.WordElement;
import org.libprunus.document.word.structure.content.WordParagraphs;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTbl;

/**
 * Writes blocks as XML in front of a placeholder paragraph; the body's own lists are not updated and must not be read
 * afterwards.
 */
final class WordBlockInsertion implements AutoCloseable {
    private final XWPFParagraph placeholder;
    private final IBody body;
    private final XmlCursor cursor;

    WordBlockInsertion(XWPFParagraph placeholder) {
        this.placeholder = placeholder;
        this.body = placeholder.getBody();
        this.cursor = placeholder.getCTP().newCursor();
    }

    XWPFParagraph newParagraph() {
        return new XWPFParagraph((CTP) WordAnchor.insertEmptyBefore(cursor, "p"), body);
    }

    XWPFTable newTable() {
        return new XWPFTable((CTTbl) WordAnchor.insertEmptyBefore(cursor, "tbl"), body);
    }

    /** A cell, header or footer must end with a paragraph, so the emptied placeholder stays after a final table. */
    void removePlaceholder() {
        if (followsTable() && (body instanceof XWPFTableCell || body instanceof XWPFHeaderFooter)) {
            emptyPlaceholder();
        } else {
            WordParagraphs.remove(placeholder);
        }
    }

    void emptyPlaceholder() {
        for (XmlObject child : WordParagraphs.childrenOf(placeholder.getCTP())) {
            if (WordElement.of(child) != WordElement.PARAGRAPH_PROPERTIES) {
                WordParagraphs.removeXml(child);
            }
        }
    }

    private boolean followsTable() {
        try (XmlCursor previous = placeholder.getCTP().newCursor()) {
            return previous.toPrevSibling() && previous.getObject() instanceof CTTbl;
        }
    }

    @Override
    public void close() {
        cursor.close();
    }
}
