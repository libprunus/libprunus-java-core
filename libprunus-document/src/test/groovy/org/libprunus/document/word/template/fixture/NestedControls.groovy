package org.libprunus.document.word.template.fixture

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.xmlbeans.XmlCursor
import org.libprunus.document.word.fixture.OpenedDocuments

final class NestedControls {
    static final int DEPTH = 50_000

    private NestedControls() {}

    static void blocks(XWPFDocument document, int depth, String text) {
        XmlCursor cursor = document.document.body.newCursor()
        cursor.toEndToken()
        depth.times { nest(cursor) }
        run(cursor, 'p', text)
        cursor.close()
    }

    static XWPFParagraph inline(XWPFDocument document, int depth, String text) {
        XWPFParagraph paragraph = document.createParagraph()
        XmlCursor cursor = paragraph.CTP.newCursor()
        cursor.toEndToken()
        depth.times { nest(cursor) }
        run(cursor, 'r', text)
        cursor.close()
        paragraph
    }

    private static void nest(XmlCursor cursor) {
        cursor.beginElement('sdt', OpenedDocuments.WORD_NAMESPACE)
        cursor.beginElement('sdtContent', OpenedDocuments.WORD_NAMESPACE)
    }

    private static void run(XmlCursor cursor, String holder, String text) {
        cursor.beginElement(holder, OpenedDocuments.WORD_NAMESPACE)
        if (holder == 'p') {
            cursor.beginElement('r', OpenedDocuments.WORD_NAMESPACE)
        }
        cursor.beginElement('t', OpenedDocuments.WORD_NAMESPACE)
        cursor.insertChars(text)
    }
}
