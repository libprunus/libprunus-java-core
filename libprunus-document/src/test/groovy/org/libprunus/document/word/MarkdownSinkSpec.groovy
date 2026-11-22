package org.libprunus.document.word

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFTable
import org.apache.xmlbeans.XmlCursor
import org.libprunus.document.word.fixture.WordTemplateBuilder
import spock.lang.Specification

class MarkdownSinkSpec extends Specification {

    private XWPFDocument document = new XWPFDocument()

    def cleanup() {
        document.close()
    }

    private MarkdownSink.Footnote footnoteSink(XWPFDocument target = document) {
        new MarkdownSink.Footnote(new MarkdownFootnoteStore(target).create(), new MarkdownStyles(target))
    }

    private static List<String> childNames(MarkdownSink.Footnote sink) {
        List<String> names = []
        XmlCursor cursor = sink.note.newCursor()
        try {
            boolean more = cursor.toFirstChild()
            while (more) {
                names << cursor.name.localPart
                more = cursor.toNextSibling()
            }
        } finally {
            cursor.close()
        }
        names
    }

    private static int marks(MarkdownSink.Footnote sink) {
        sink.note.domNode.getElementsByTagNameNS('*', 'footnoteRef').length
    }

    def 'a sink that wrote no block leaves the emptied placeholder and one that wrote a block removes it'() {
        given:
        XWPFDocument target = new XWPFDocument(new ByteArrayInputStream(WordTemplateBuilder.template().paragraph('{{note}}').build()))
        XWPFParagraph placeholder = target.paragraphs[0]

        when:
        MarkdownSink.Insertion sink = new MarkdownSink.Insertion(placeholder)
        if (writeBlock) {
            sink.newParagraph().createRun().setText('written')
        }
        sink.removePlaceholder()
        sink.close()

        then:
        new XWPFParagraph(target.document.body.PArray[0], target).text == expectedFirstText
        target.document.body.sizeOfPArray() == 1

        cleanup:
        target.close()

        where:
        writeBlock || expectedFirstText
        false      || ''
        true       || 'written'
    }

    def 'the first paragraph of a footnote opens with the mark of the footnote and a space and the next ones do not'() {
        given:
        MarkdownSink.Footnote sink = footnoteSink()

        when:
        XWPFParagraph first = sink.newParagraph()
        XWPFParagraph second = sink.newParagraph()
        second.createRun().setText('text')

        then:
        verifyAll {
            childNames(sink) == ['p', 'p']
            marks(sink) == 1
            first.runs.size() == 2
            first.runs[1].text() == ' '
            second.runs*.text() == ['text']
            first.runs[0].verticalAlignment.toString() == 'superscript'
        }
    }

    def 'the mark takes the footnote reference style of the template when it has one'() {
        given:
        XWPFDocument styled = new XWPFDocument(new ByteArrayInputStream(WordTemplateBuilder.template().characterStyle('FootnoteReference', 'footnote reference').build()))
        MarkdownSink.Footnote sink = footnoteSink(styled)

        when:
        XWPFParagraph paragraph = sink.newParagraph()

        then:
        verifyAll {
            paragraph.runs[0].style == 'FootnoteReference'
            paragraph.runs[0].verticalAlignment.toString() == 'baseline'
        }

        cleanup:
        styled.close()
    }

    def 'a footnote that starts with a table holds a paragraph for the mark before it'() {
        given:
        MarkdownSink.Footnote sink = footnoteSink()

        when:
        XWPFTable table = sink.newTable()

        then:
        verifyAll {
            childNames(sink) == ['p', 'tbl']
            marks(sink) == 1
        }
    }

    def 'a table after a paragraph of a footnote needs no paragraph of its own for the mark'() {
        given:
        MarkdownSink.Footnote sink = footnoteSink()
        sink.newParagraph()

        when:
        sink.newTable()

        then:
        verifyAll {
            childNames(sink) == ['p', 'tbl']
            marks(sink) == 1
        }
    }

    def 'a footnote without blocks gets the paragraph of its mark when it is finished'() {
        given:
        MarkdownSink.Footnote sink = footnoteSink()

        when:
        sink.finish()

        then:
        verifyAll {
            childNames(sink) == ['p']
            marks(sink) == 1
        }
    }

    def 'a footnote that ends with a table gets an empty paragraph after it when it is finished'() {
        given:
        MarkdownSink.Footnote sink = footnoteSink()
        sink.newParagraph()
        sink.newTable()

        when:
        sink.finish()

        then:
        verifyAll {
            childNames(sink) == ['p', 'tbl', 'p']
            marks(sink) == 1
        }
    }

    def 'a footnote that ends with a paragraph is left as it is when it is finished'() {
        given:
        MarkdownSink.Footnote sink = footnoteSink()
        sink.newParagraph()
        sink.newTable()
        sink.newParagraph()

        when:
        sink.finish()

        then:
        childNames(sink) == ['p', 'tbl', 'p']
    }
}
