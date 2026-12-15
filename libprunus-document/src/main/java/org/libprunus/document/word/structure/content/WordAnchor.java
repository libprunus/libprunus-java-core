package org.libprunus.document.word.structure.content;

import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlObject;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTbl;

// Everything is inserted as XML in front of the anchor and wrapped afterwards; the library's lists of a body
// are never updated, so nothing may read them once a fill has started.
public record WordAnchor(XWPFParagraph paragraph) {
    public XWPFParagraph copyOf(XWPFParagraph prototype) {
        return new XWPFParagraph((CTP) copyXml(prototype.getCTP()), paragraph.getBody());
    }

    public XWPFTable copyOf(XWPFTable prototype) {
        return new XWPFTable((CTTbl) copyXml(prototype.getCTTbl()), paragraph.getBody(), false);
    }

    public XmlObject copyXml(XmlObject element) {
        try (XmlCursor source = element.newCursor();
                XmlCursor target = paragraph.getCTP().newCursor()) {
            source.copyXml(target);
            target.toPrevSibling();
            return target.getObject();
        }
    }

    /** Leaves {@code cursor} where it was, after the element, which is empty and returned. */
    public static XmlObject insertEmptyBefore(XmlCursor cursor, String localName) {
        cursor.beginElement(localName, WordElement.WORD_NAMESPACE);
        cursor.toParent();
        XmlObject created = cursor.getObject();
        cursor.toEndToken();
        cursor.toNextToken();
        return created;
    }
}
