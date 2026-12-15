package org.libprunus.document.word.markdown.content

import static org.libprunus.document.word.fixture.OpenedDocuments.open

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFHeaderFooter
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFTableCell
import org.apache.xmlbeans.XmlObject
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.structure.content.WordParagraphs
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTbl
import spock.lang.Specification

class WordBlockInsertionSpec extends Specification {

    private static byte[] templateOf(String kind) {
        switch (kind) {
            case 'body': return WordTemplateBuilder.template().paragraph('{{note}}').build()
            case 'cell': return WordTemplateBuilder.template().table([['{{note}}']]).build()
            default: return WordTemplateBuilder.template().paragraph('x').header('{{note}}').build()
        }
    }

    private static XWPFParagraph placeholderIn(XWPFDocument document) {
        WordParagraphs.hosts(document)*.paragraph().find { it.text == '{{note}}' }
    }

    private static List<String> blocksOf(XWPFParagraph placeholder, XWPFDocument document) {
        XmlObject container
        if (placeholder.body instanceof XWPFDocument) {
            container = document.document.body
        } else if (placeholder.body instanceof XWPFTableCell) {
            container = placeholder.body.CTTc
        } else {
            container = (placeholder.body as XWPFHeaderFooter)._getHdrFtr()
        }
        WordParagraphs.childrenOf(container).findAll { it instanceof CTP || it instanceof CTTbl }.collect {
            it instanceof CTP ? new XWPFParagraph(it as CTP, document).text : 'table'
        }
    }

    def 'blocks are written in front of the placeholder in the order asked in every kind of body'() {
        given:
        XWPFDocument document = open(templateOf(kind))
        XWPFParagraph placeholder = placeholderIn(document)

        when:
        XWPFParagraph first
        def table
        XWPFParagraph last
        try (WordBlockInsertion insertion = new WordBlockInsertion(placeholder)) {
            first = insertion.newParagraph()
            first.createRun().setText('one')
            table = insertion.newTable()
            last = insertion.newParagraph()
            last.createRun().setText('two')
        }

        then:
        verifyAll {
            blocksOf(placeholder, document) == ['one', 'table', 'two', '{{note}}']
            first.body.is(placeholder.body)
            table.body.is(placeholder.body)
            table.rows.size() == 1
            last.body.is(placeholder.body)
        }

        cleanup:
        document.close()

        where:
        kind << ['body', 'cell', 'header']
    }

    def 'removing the placeholder after a paragraph leaves only the blocks'() {
        given:
        XWPFDocument document = open(templateOf(kind))
        XWPFParagraph placeholder = placeholderIn(document)

        when:
        try (WordBlockInsertion insertion = new WordBlockInsertion(placeholder)) {
            insertion.newParagraph().createRun().setText('one')
            insertion.removePlaceholder()
        }

        then:
        blocksOf(placeholder, document) == ['one']

        cleanup:
        document.close()

        where:
        kind << ['body', 'cell', 'header']
    }

    def 'removing the placeholder after a final table keeps an emptied paragraph in a cell or a header and drops it in the body'() {
        given:
        XWPFDocument document = open(templateOf(kind))
        XWPFParagraph placeholder = placeholderIn(document)

        when:
        try (WordBlockInsertion insertion = new WordBlockInsertion(placeholder)) {
            insertion.newTable()
            insertion.removePlaceholder()
        }

        then:
        blocksOf(placeholder, document) == expected

        cleanup:
        document.close()

        where:
        kind     || expected
        'body'   || ['table']
        'cell'   || ['table', '']
        'header' || ['table', '']
    }

    def 'the emptied placeholder kept after a final table keeps its paragraph properties and loses everything else'() {
        given:
        XWPFDocument document = open(templateOf('cell'))
        XWPFParagraph placeholder = placeholderIn(document)
        placeholder.setStyle('Summary')

        when:
        try (WordBlockInsertion insertion = new WordBlockInsertion(placeholder)) {
            insertion.newTable()
            insertion.removePlaceholder()
        }

        then:
        verifyAll {
            placeholder.CTP.isSetPPr()
            placeholder.CTP.sizeOfRArray() == 0
        }

        cleanup:
        document.close()
    }

    def 'removing the placeholder with nothing inserted leaves a cell or a header with one empty paragraph and a body with none'() {
        given:
        XWPFDocument document = open(templateOf(kind))
        XWPFParagraph placeholder = placeholderIn(document)

        when:
        try (WordBlockInsertion insertion = new WordBlockInsertion(placeholder)) {
            insertion.removePlaceholder()
        }

        then:
        blocksOf(placeholder, document) == expected

        cleanup:
        document.close()

        where:
        kind     || expected
        'body'   || []
        'cell'   || ['']
        'header' || ['']
    }

    def 'emptying the placeholder keeps it as one empty paragraph with its properties in every kind of body'() {
        given:
        XWPFDocument document = open(templateOf(kind))
        XWPFParagraph placeholder = placeholderIn(document)
        placeholder.setStyle('Summary')

        when:
        try (WordBlockInsertion insertion = new WordBlockInsertion(placeholder)) {
            insertion.emptyPlaceholder()
        }

        then:
        verifyAll {
            blocksOf(placeholder, document) == ['']
            placeholder.CTP.isSetPPr()
            placeholder.CTP.sizeOfRArray() == 0
        }

        cleanup:
        document.close()

        where:
        kind << ['body', 'cell', 'header']
    }

    def 'a paragraph after a table restores the paragraph ending so the placeholder is removed'() {
        given:
        XWPFDocument document = open(templateOf('cell'))
        XWPFParagraph placeholder = placeholderIn(document)

        when:
        try (WordBlockInsertion insertion = new WordBlockInsertion(placeholder)) {
            insertion.newTable()
            insertion.newParagraph().createRun().setText('after')
            insertion.removePlaceholder()
        }

        then:
        blocksOf(placeholder, document) == ['table', 'after']

        cleanup:
        document.close()
    }

    def 'a very large number of paragraphs can be written into one cell'() {
        given:
        XWPFDocument document = open(templateOf('cell'))
        XWPFParagraph placeholder = placeholderIn(document)

        when:
        try (WordBlockInsertion insertion = new WordBlockInsertion(placeholder)) {
            30_000.times { insertion.newParagraph() }
            insertion.removePlaceholder()
        }

        then:
        blocksOf(placeholder, document).size() == 30_000

        cleanup:
        document.close()
    }
}
