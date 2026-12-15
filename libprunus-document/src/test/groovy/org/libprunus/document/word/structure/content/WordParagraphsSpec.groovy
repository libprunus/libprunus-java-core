package org.libprunus.document.word.structure.content

import static org.libprunus.document.word.fixture.OpenedDocuments.open
import static org.libprunus.document.word.fixture.OpenedDocuments.paragraphWith

import org.apache.poi.wp.usermodel.HeaderFooterType
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFHeader
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFTable
import org.apache.poi.xwpf.usermodel.XWPFTableCell
import org.apache.xmlbeans.XmlObject
import org.libprunus.document.word.fixture.OpenedDocuments
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.structure.WordLocation
import org.libprunus.document.word.structure.WordStory
import org.libprunus.document.word.template.fixture.NestedControls
import org.libprunus.document.word.template.fixture.UnwalkedTemplates
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTBody
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSdtBlock
import spock.lang.Specification

class WordParagraphsSpec extends Specification {

    private enum RemainingBlock {
        TABLE {
            void addTo(XmlObject holder) {
                holder.addNewTbl()
            }
        },
        CONTENT_CONTROL {
            void addTo(XmlObject holder) {
                holder.addNewSdt()
            }
        }

        abstract void addTo(XmlObject holder)
    }

    private static byte[] nestedDocument() {
        XWPFDocument document = new XWPFDocument()
        document.createParagraph().createRun().setText('a')
        XWPFTable table = document.createTable(1, 2)
        table.getRow(0).getCell(0).paragraphs[0].createRun().setText('b')
        XWPFTableCell cell = table.getRow(0).getCell(1)
        cell.paragraphs[0].createRun().setText('c')
        cell.getCTTc().addNewTbl().addNewTr().addNewTc().addNewP().addNewR().addNewT().setStringValue('d')
        document.createParagraph().createRun().setText('e')
        document.createHeader(HeaderFooterType.DEFAULT).createParagraph().createRun().setText('h')
        document.createFooter(HeaderFooterType.DEFAULT).createParagraph().createRun().setText('f')
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        document.write(out)
        document.close()
        out.toByteArray()
    }

    private static List<String> textsIn(XmlObject container, XWPFDocument document) {
        WordParagraphs.childrenOf(container).findAll { it instanceof CTP }.collect { new XWPFParagraph(it as CTP, document).text }
    }

    private static List<String> bodyTexts(XWPFDocument document) {
        textsIn(document.document.body, document)
    }

    def 'hosts are listed with their ordinals body first with nested tables in document order then headers then footers'() {
        given:
        XWPFDocument document = open(nestedDocument())

        when:
        List<WordParagraphs.Host> hosts = WordParagraphs.hosts(document)

        then:
        verifyAll {
            hosts*.paragraph()*.text == ['a', 'b', 'c', 'd', 'e', 'h', 'f']
            hosts*.location() == (1..5).collect { new WordLocation(WordStory.BODY, 1, it) } + [new WordLocation(WordStory.HEADER_DEFAULT, 1, 1), new WordLocation(WordStory.FOOTER_DEFAULT, 1, 1)]
            hosts*.container().every { it == WordParagraphs.Container.FLOW }
        }

        cleanup:
        document.close()
    }

    def 'the paragraphs of a row include those of nested tables in order'() {
        given:
        XWPFDocument document = open(nestedDocument())

        expect:
        WordParagraphs.paragraphsOf(document.tables[0].getRow(0))*.text == ['b', 'c', 'd']

        cleanup:
        document.close()
    }

    def 'the paragraphs of a row leave out the elements of its cells that are no paragraph'() {
        given:
        XWPFDocument document = open(nestedDocument())
        document.tables[0].getRow(0).getCell(0).CTTc.addNewTcPr()

        expect:
        WordParagraphs.paragraphsOf(document.tables[0].getRow(0))*.text == ['b', 'c', 'd']

        cleanup:
        document.close()
    }

    def 'an element is removed by its xml and the children of a container are listed in order'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('one').paragraph('two').build())
        CTBody body = document.document.body

        when:
        List<XmlObject> children = WordParagraphs.childrenOf(body)
        WordParagraphs.removeXml(children[0])

        then:
        verifyAll {
            children.size() == 2
            body.sizeOfPArray() == 1
            new XWPFParagraph(body.getPArray(0), document).text == 'two'
        }

        cleanup:
        document.close()
    }

    def 'a paragraph removed from the body leaves the others in order'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('one').paragraph('two').paragraph('three').build())

        when:
        WordParagraphs.remove(paragraphWith(document, 'two'))

        then:
        bodyTexts(document) == ['one', 'three']

        cleanup:
        document.close()
    }

    def 'a paragraph removed from a cell leaves the others and the last one is replaced by an empty paragraph'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().table([[['one', 'two']]]).build())
        XWPFTableCell cell = document.tables[0].getRow(0).getCell(0)
        XWPFParagraph first = cell.paragraphs[0]
        XWPFParagraph second = cell.paragraphs[1]

        when:
        WordParagraphs.remove(first)
        List<String> afterFirst = textsIn(cell.CTTc, document)
        WordParagraphs.remove(second)

        then:
        verifyAll {
            afterFirst == ['two']
            textsIn(cell.CTTc, document) == ['']
        }

        cleanup:
        document.close()
    }

    def 'a table removed from the body leaves the other elements'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('one').table([['x']]).paragraph('two').build())

        when:
        WordParagraphs.remove(document.tables[0])

        then:
        verifyAll {
            document.document.body.sizeOfTblArray() == 0
            bodyTexts(document) == ['one', 'two']
        }

        cleanup:
        document.close()
    }

    def 'a table removed from a cell that holds nothing else is replaced by an empty paragraph'() {
        given:
        XWPFDocument document = open(nestedDocument())
        XWPFTableCell cell = document.tables[0].getRow(0).getCell(1)
        XWPFTable nested = cell.tables[0]
        XWPFParagraph paragraph = cell.paragraphs[0]

        when:
        WordParagraphs.remove(paragraph)
        WordParagraphs.remove(nested)

        then:
        verifyAll {
            cell.CTTc.sizeOfTblArray() == 0
            textsIn(cell.CTTc, document) == ['']
        }

        cleanup:
        document.close()
    }

    def 'paragraphs of content controls are walked in document order and hosted in the control'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('a').contentControl('b').table([['c']]).contentControl('d').paragraph('e').build())

        when:
        List<WordParagraphs.Host> hosts = WordParagraphs.hosts(document)

        then:
        verifyAll {
            hosts*.paragraph()*.text == ['a', 'b', 'c', 'd', 'e']
            hosts*.container() == [WordParagraphs.Container.FLOW, WordParagraphs.Container.CONTENT_CONTROL, WordParagraphs.Container.FLOW, WordParagraphs.Container.CONTENT_CONTROL, WordParagraphs.Container.FLOW]
        }

        cleanup:
        document.close()
    }

    def 'a table and a nested control inside a block control are walked and hosted in the control'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('a').contentControlWithTable([['t', 'u'], ['v', 'w']]).nestedContentControl('n').paragraph('z').build())

        when:
        List<WordParagraphs.Host> hosts = WordParagraphs.hosts(document)

        then:
        verifyAll {
            hosts*.paragraph()*.text == ['a', 't', 'u', 'v', 'w', '', 'n', 'z']
            hosts*.container() == [WordParagraphs.Container.FLOW] + [WordParagraphs.Container.CONTENT_CONTROL] * 6 + [WordParagraphs.Container.FLOW]
            hosts*.location()*.paragraph() == (1..8).toList()
        }

        cleanup:
        document.close()
    }

    def 'the paragraphs of one block control are its own in document order'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('a').contentControlWithTable([['t']]).build())
        CTSdtBlock control = document.document.body.getSdtArray(0)

        expect:
        WordParagraphs.paragraphsOf(document, control)*.text == ['t', '']

        cleanup:
        document.close()
    }

    def 'a content control without content holds no paragraph'() {
        given:
        XWPFDocument source = new XWPFDocument()
        source.createParagraph().createRun().setText('a')
        source.document.body.addNewSdt()
        XWPFDocument document = open(OpenedDocuments.write(source))

        expect:
        WordParagraphs.hosts(document)*.paragraph()*.text == ['a']

        cleanup:
        source.close()
        document.close()
    }

    def 'a block element holding a marker that the walk leaves out takes the position of one paragraph'() {
        given:
        XWPFDocument document = open(UnwalkedTemplates.blockChild(['a', 'b'], UnwalkedTemplates.customXml('{{x}}'), ['c']))

        when:
        List<WordParagraphs.Host> hosts = WordParagraphs.hosts(document)

        then:
        verifyAll {
            hosts*.location()*.paragraph() == [1, 2, 3, 4, 5]
            hosts.collect { it instanceof WordParagraphs.Host.UnsupportedBlock } == [false, false, true, false, false]
            hosts[2] == new WordParagraphs.Host.UnsupportedBlock(new WordLocation(WordStory.BODY, 1, 3))
            hosts.findAll { it instanceof WordParagraphs.Host.Paragraph }*.paragraph()*.text == ['a', 'b', 'anchor', 'c']
        }

        cleanup:
        document.close()
    }

    def 'a block element the walk leaves out holding no marker or an escaped one takes no position'() {
        given:
        XWPFDocument document = open(UnwalkedTemplates.blockChild(['a'], UnwalkedTemplates.customXml(text), ['c']))

        when:
        List<WordParagraphs.Host> hosts = WordParagraphs.hosts(document)

        then:
        verifyAll {
            hosts*.location()*.paragraph() == [1, 2, 3]
            hosts.every { it instanceof WordParagraphs.Host.Paragraph }
            hosts*.paragraph()*.text == ['a', 'anchor', 'c']
        }

        cleanup:
        document.close()

        where:
        text << ['plain', '\\{{x}}']
    }

    def 'a marker in a note or comment is hosted at that note or comment and its paragraph, separators not counted'() {
        given:
        XWPFDocument document = open(UnwalkedTemplates.notes(['body'], [['one {{a}}', 'two'], ['three', '{{b}}']], [['four'], ['{{e}}']], [['{{c}}'], ['five']], separators))

        when:
        List<WordParagraphs.Host> hosts = WordParagraphs.hosts(document)

        then:
        verifyAll {
            hosts*.location() == [
                new WordLocation(WordStory.BODY, 1, 1),
                new WordLocation(WordStory.FOOTNOTE, 1, 1),
                new WordLocation(WordStory.FOOTNOTE, 2, 2),
                new WordLocation(WordStory.ENDNOTE, 2, 1),
                new WordLocation(WordStory.COMMENT, 1, 1)
            ]
            hosts[1..-1].every { it instanceof WordParagraphs.Host.UnsupportedBlock }
        }

        cleanup:
        document.close()

        where:
        separators << [false, true]
    }

    def 'a block element in a note is counted as one paragraph only when it holds a marker'() {
        given:
        XWPFDocument document = open(UnwalkedTemplates.notes(['body'], [[UnwalkedTemplates.customXml(text), 'two', 'three {{b}}']], [], [], false))

        when:
        List<WordParagraphs.Host> hosts = WordParagraphs.hosts(document)

        then:
        hosts*.location() == [new WordLocation(WordStory.BODY, 1, 1)] + expectedParagraphs.collect { new WordLocation(WordStory.FOOTNOTE, 1, it) }

        cleanup:
        document.close()

        where:
        text      || expectedParagraphs
        '{{a}}'   || [1, 3]
        'plain'   || [2]
    }

    def 'a document without notes lists the paragraphs of its body only'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('a').build())

        expect:
        WordParagraphs.hosts(document)*.location() == [new WordLocation(WordStory.BODY, 1, 1)]

        cleanup:
        document.close()
    }

    def 'a paragraph and a table removed from a header leave the other elements and the last block is replaced by an empty paragraph'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('body').header('one').build())
        XWPFHeader header = document.headerList[0]
        header.createParagraph().createRun().setText('two')
        XWPFTable table = header.createTable(1, 1)
        XWPFParagraph first = header.paragraphs[0]
        XWPFParagraph second = header.paragraphs[1]

        when:
        WordParagraphs.remove(first)
        WordParagraphs.remove(table)
        List<String> afterTable = textsIn(header._getHdrFtr(), document)
        WordParagraphs.remove(second)

        then:
        verifyAll {
            afterTable == ['two']
            header._getHdrFtr().sizeOfTblArray() == 0
            textsIn(header._getHdrFtr(), document) == ['']
        }

        cleanup:
        document.close()
    }

    def 'elements removed together from a body leave the others in order'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('a').table([['t']]).paragraph('b').paragraph('c').build())

        when:
        WordParagraphs.removeAll(document, [paragraphWith(document, 'a'), paragraphWith(document, 'c')], [document.tables[0]])

        then:
        verifyAll {
            bodyTexts(document) == ['b']
            document.document.body.sizeOfTblArray() == 0
        }

        cleanup:
        document.close()
    }

    def 'every block removed together from a cell is replaced by one empty paragraph'() {
        given:
        XWPFDocument document = open(nestedDocument())
        XWPFTableCell cell = document.tables[0].getRow(0).getCell(1)

        when:
        WordParagraphs.removeAll(cell, cell.paragraphs, cell.tables)

        then:
        verifyAll {
            cell.CTTc.sizeOfTblArray() == 0
            textsIn(cell.CTTc, document) == ['']
        }

        cleanup:
        document.close()
    }

    def 'a cell or a header that still holds a table or a content control after a removal gets no empty paragraph'() {
        given:
        XWPFDocument source = new XWPFDocument()
        source.createParagraph().createRun().setText('body')
        def cell = source.createTable(1, 1).getRow(0).getCell(0)
        def header = source.createHeader(HeaderFooterType.DEFAULT)
        [cell.CTTc, header._getHdrFtr()].each { holder -> remaining.addTo(holder) }
        XWPFDocument document = open(OpenedDocuments.write(source))
        def reopenedCell = document.tables[0].getRow(0).getCell(0)
        def reopenedHeader = document.headerList[0]

        when:
        WordParagraphs.remove(reopenedCell.paragraphs[0])
        WordParagraphs.remove(reopenedHeader.paragraphs[0])

        then:
        verifyAll {
            reopenedCell.CTTc.sizeOfPArray() == 0
            reopenedHeader._getHdrFtr().sizeOfPArray() == 0
        }

        cleanup:
        source.close()
        document.close()

        where:
        remaining << RemainingBlock.values()
    }

    def 'block content controls nested far deeper than a call stack allows are walked without exhausting the stack'() {
        given:
        XWPFDocument document = new XWPFDocument()
        NestedControls.blocks(document, NestedControls.DEPTH, 'deep')

        when:
        List<WordParagraphs.Host> hosts = WordParagraphs.hosts(document)
        List<XWPFParagraph> inControl = WordParagraphs.paragraphsOf(document, document.document.body.getSdtArray(0))

        then:
        verifyAll {
            hosts.size() == 1
            hosts[0].container() == WordParagraphs.Container.CONTENT_CONTROL
            hosts[0].paragraph().text == 'deep'
            inControl*.text == ['deep']
        }

        cleanup:
        document.close()
    }
}
