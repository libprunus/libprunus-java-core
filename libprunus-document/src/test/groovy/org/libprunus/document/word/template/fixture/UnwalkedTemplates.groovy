package org.libprunus.document.word.template.fixture

import java.math.BigInteger
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFEndnote
import org.apache.poi.xwpf.usermodel.XWPFFootnote
import org.apache.xmlbeans.XmlCursor
import org.apache.xmlbeans.XmlObject
import org.libprunus.document.word.fixture.OpenedDocuments
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTFtnEdn
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STFtnEdn

final class UnwalkedTemplates {
    private UnwalkedTemplates() {}

    // POI's high-level API cannot build a block element the library does not walk, so it is written as raw XML.
    static byte[] blockChild(List<String> before, String element, List<String> after) {
        XWPFDocument document = new XWPFDocument()
        before.each { document.createParagraph().createRun().setText(it) }
        document.createParagraph().createRun().setText('anchor')
        after.each { document.createParagraph().createRun().setText(it) }
        OpenedDocuments.insertBefore(document.paragraphs[before.size()], element)
        byte[] bytes = OpenedDocuments.write(document)
        document.close()
        bytes
    }

    static String customXml(String text) {
        "<w:customXml w:element=\"section\"><w:p><w:r><w:t>${text}</w:t></w:r></w:p></w:customXml>".toString()
    }

    static byte[] notes(List<String> body, List<List<String>> footnotes, List<List<String>> endnotes, List<List<String>> comments, boolean separators) {
        XWPFDocument document = new XWPFDocument()
        body.each { document.createParagraph().createRun().setText(it) }
        if (separators) {
            separator(document, -1, STFtnEdn.SEPARATOR)
            separator(document, 0, STFtnEdn.CONTINUATION_SEPARATOR)
        }
        footnotes.each { List<String> texts ->
            XWPFFootnote note = document.createFootnote()
            texts.each { text -> text.startsWith('<') ? append(note.CTFtnEdn, text) : note.createParagraph().createRun().setText(text) }
        }
        endnotes.each { List<String> texts ->
            XWPFEndnote note = document.createEndnote()
            texts.each { note.createParagraph().createRun().setText(it) }
        }
        comments.eachWithIndex { List<String> texts, int index ->
            def comment = document.createComments().createComment(BigInteger.valueOf(index))
            texts.each { comment.createParagraph().createRun().setText(it) }
        }
        byte[] bytes = OpenedDocuments.write(document)
        document.close()
        bytes
    }

    private static void append(XmlObject container, String element) {
        XmlObject fragment = XmlObject.Factory.parse("<w:wrapper xmlns:w=\"${OpenedDocuments.WORD_NAMESPACE}\">${element}</w:wrapper>".toString())
        XmlCursor source = fragment.newCursor()
        source.toFirstChild()
        source.toFirstChild()
        XmlCursor target = container.newCursor()
        target.toEndToken()
        source.copyXml(target)
        source.close()
        target.close()
    }

    private static void separator(XWPFDocument document, int id, STFtnEdn.Enum type) {
        CTFtnEdn note = CTFtnEdn.Factory.newInstance()
        note.setType(type)
        note.setId(BigInteger.valueOf(id))
        note.addNewP().addNewR().addNewSeparator()
        document.createFootnotes().addFootnote(note)
    }
}
