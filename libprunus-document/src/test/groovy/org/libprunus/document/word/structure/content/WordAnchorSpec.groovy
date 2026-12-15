package org.libprunus.document.word.structure.content

import static org.libprunus.document.word.fixture.OpenedDocuments.open
import static org.libprunus.document.word.fixture.OpenedDocuments.paragraphWith

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFTable
import org.apache.xmlbeans.XmlObject
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP
import spock.lang.Specification

class WordAnchorSpec extends Specification {

    private static List<String> textsIn(XmlObject container, XWPFDocument document) {
        WordParagraphs.childrenOf(container).findAll { it instanceof CTP }.collect { new XWPFParagraph(it as CTP, document).text }
    }

    def 'a paragraph copy is written before the anchor as xml, wrapped with its runs and independent of its prototype'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('one', 'more').paragraph('two').build())
        XWPFParagraph prototype = paragraphWith(document, 'onemore')

        when:
        XWPFParagraph copy = new WordAnchor(paragraphWith(document, 'two')).copyOf(prototype)
        copy.runs[0].setText('changed', 0)

        then:
        verifyAll {
            textsIn(document.document.body, document) == ['onemore', 'changedmore', 'two']
            copy.getBody().is(document)
            copy.runs.size() == 2
            prototype.runs[0].text() == 'one'
        }

        cleanup:
        document.close()
    }

    def 'a paragraph copy is written before the anchor in a table cell and belongs to the cell'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().table([[['one', 'two']]]).build())
        def cell = document.tables[0].getRow(0).getCell(0)

        when:
        XWPFParagraph copy = new WordAnchor(cell.paragraphs[1]).copyOf(cell.paragraphs[0])

        then:
        verifyAll {
            textsIn(cell.CTTc, document) == ['one', 'one', 'two']
            copy.getBody().is(cell)
        }

        cleanup:
        document.close()
    }

    def 'a table copy is written before the anchor with its rows wrapped and is independent of its prototype'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().table([['a', 'b'], ['c', 'd']]).paragraph('anchor').build())
        XWPFTable prototype = document.tables[0]

        when:
        XWPFTable copy = new WordAnchor(paragraphWith(document, 'anchor')).copyOf(prototype)
        copy.getRow(0).getCell(0).paragraphs[0].runs[0].setText('changed', 0)

        then:
        verifyAll {
            document.document.body.sizeOfTblArray() == 2
            WordParagraphs.childrenOf(document.document.body)*.class*.interfaces*.first()*.simpleName.take(3) == ['CTTbl', 'CTTbl', 'CTP']
            document.document.body.getTblArray(1).is(copy.CTTbl)
            copy.rows.size() == 2
            copy.rows.collect { row -> row.tableCells*.text } == [['changed', 'b'], ['c', 'd']]
            prototype.rows.collect { row -> row.tableCells*.text } == [['a', 'b'], ['c', 'd']]
        }

        cleanup:
        document.close()
    }

    def 'an empty element is inserted in front of the element the cursor stands at and the cursor stays there'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('anchor').build())
        CTP anchor = paragraphWith(document, 'anchor').CTP
        def cursor = anchor.newCursor()

        when:
        CTP first = WordAnchor.insertEmptyBefore(cursor, 'p') as CTP
        first.addNewR().addNewT().setStringValue('first')
        CTP second = WordAnchor.insertEmptyBefore(cursor, 'p') as CTP
        second.addNewR().addNewT().setStringValue('second')

        then:
        verifyAll {
            textsIn(document.document.body, document) == ['first', 'second', 'anchor']
            cursor.getObject().is(anchor)
        }

        cleanup:
        cursor.close()
        document.close()
    }

    def 'an element of any kind is copied before the anchor as the same kind of xml'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('one').paragraph('anchor').build())

        when:
        def copy = new WordAnchor(paragraphWith(document, 'anchor')).copyXml(paragraphWith(document, 'one').CTP)

        then:
        verifyAll {
            document.document.body.sizeOfPArray() == 3
            document.document.body.getPArray(1).is(copy)
            copy.xmlText() == paragraphWith(document, 'one').CTP.xmlText()
        }

        cleanup:
        document.close()
    }
}
