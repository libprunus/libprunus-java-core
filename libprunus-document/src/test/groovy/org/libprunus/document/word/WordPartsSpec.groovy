package org.libprunus.document.word

import static org.libprunus.document.word.fixture.OpenedDocuments.open

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFTable
import org.apache.poi.xwpf.usermodel.XWPFTableCell
import org.libprunus.document.template.TemplateField
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.word.fixture.OpenedDocuments
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP
import spock.lang.Specification
import spock.lang.Timeout

class WordPartsSpec extends Specification {

    private static XWPFParagraph paragraphWith(XWPFDocument document, String text) {
        WordParagraphs.hosts(document)*.paragraph().find { it.text == text }
    }

    private static WordParts.Extent extentOf(XWPFDocument document) {
        WordParts.locate(new WordParts.Markers(paragraphWith(document, '{{#x}}'), paragraphWith(document, '{{/x}}')), new IdentityHashMap())
    }

    private static List<WordValues> items(XWPFDocument document, int count) {
        WordValues.Ready prepared = WordValues.prepare(
                [new TemplateField.Part('x', [new TemplateField.Text('name')])],
                TemplateValues.builder().part('x', (0..<count).collect { TemplateValues.builder().text('name', "n${it}".toString()).build() }).build(),
                document,
                WordLimitsBuilder.limits()) as WordValues.Ready
        prepared.values().part('x')
    }

    private static List<List<String>> expand(XWPFDocument document, int count) {
        List<List<String>> calls = []
        WordParts.expand(extentOf(document), items(document, count), { prototype, copy, item -> calls << [new XWPFParagraph(prototype, document).text, copy.text] } as WordParts.Filler)
        calls
    }

    private static List<String> bodyTexts(XWPFDocument document) {
        WordParagraphs.childrenOf(document.document.body).findAll { it instanceof CTP }.collect { new XWPFParagraph(it as CTP, document).text }
    }

    private static List<XWPFTable> tablesOf(XWPFDocument document) {
        document.document.body.tblArray.collect { new XWPFTable(it, document, false) }
    }

    private static void shape(XWPFTable table, List<String> changes) {
        if (changes.contains('withoutProperties')) WordParagraphs.removeXml(table.CTTbl.tblPr)
        if (changes.contains('withGrid')) table.CTTbl.addNewTblGrid()
    }

    private static byte[] nestedRowDocument(String nestedText) {
        XWPFDocument document = new XWPFDocument()
        XWPFTable table = document.createTable(1, 2)
        table.getRow(0).getCell(0).paragraphs[0].createRun().setText('{{#x}}')
        XWPFTableCell cell = table.getRow(0).getCell(1)
        cell.getCTTc().addNewTbl().addNewTr().addNewTc().addNewP().addNewR().addNewT().setStringValue(nestedText)
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        document.write(out)
        document.close()
        out.toByteArray()
    }

    def 'markers in one body are an extent of the paragraphs between them'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('{{#x}}').paragraph('p').paragraph('q').paragraph('{{/x}}').build())

        when:
        WordParts.Extent extent = extentOf(document)

        then:
        verifyAll {
            extent instanceof WordParts.Paragraphs
            extent.pieces().size() == 2
        }

        cleanup:
        document.close()
    }

    def 'markers in two cells of one row are an extent of that row'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().table([['{{#x}}', 'p', '{{/x}}']]).build())

        when:
        WordParts.Extent extent = extentOf(document)

        then:
        verifyAll {
            extent instanceof WordParts.SingleRow
            extent.row().is(document.tables[0].getRow(0))
        }

        cleanup:
        document.close()
    }

    def 'markers in two rows of one table are an extent of the rows from one marker row to the other'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().table([['{{#x}}'], ['p'], ['{{/x}}']]).build())

        when:
        WordParts.Extent extent = extentOf(document)

        then:
        verifyAll {
            extent instanceof WordParts.Rows
            extent.markers().start().is(document.tables[0].getRow(0))
            extent.markers().end().is(document.tables[0].getRow(2))
        }

        cleanup:
        document.close()
    }

    def 'markers in different containers that no repetition can span have no extent'() {
        given:
        XWPFDocument document = open(builder.build())

        expect:
        extentOf(document) == null

        cleanup:
        document.close()

        where:
        builder << [
            WordTemplateBuilder.template().paragraph('{{#x}}').table([['{{/x}}']]),
            WordTemplateBuilder.template().table([['{{#x}}']]).paragraph('{{/x}}'),
            WordTemplateBuilder.template().table([['{{#x}}']]).paragraph('p').table([['{{/x}}']])
        ]
    }

    def 'markers with a table between them in one body are an extent holding every element between'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('{{#x}}').table([['p']]).paragraph('q').paragraph('{{/x}}').build())

        when:
        WordParts.Extent extent = extentOf(document)

        then:
        verifyAll {
            extent instanceof WordParts.Paragraphs
            extent.pieces().size() == 2
        }

        cleanup:
        document.close()
    }

    def 'a marker row holds only the marker when every other paragraph of the row is blank'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().table([[['{{#x}}', other], second]]).build())

        expect:
        WordParts.rowHoldsOnly(document.tables[0].getRow(0), paragraphWith(document, '{{#x}}')) == expected

        cleanup:
        document.close()

        where:
        other  | second   || expected
        ''     | ''       || true
        ' '    | ' '      || true
        'more' | ''       || false
        ''     | 'beside' || false
    }

    def 'a single row may hold anything between its markers and only blank text outside them'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().table([cells]).build())

        expect:
        WordParts.outsideSpanHoldsOnly(document.tables[0].getRow(0), new WordParts.Markers(paragraphWith(document, '{{#x}}'), paragraphWith(document, '{{/x}}'))) == expected

        cleanup:
        document.close()

        where:
        cells                                          || expected
        ['{{#x}}', '{{a}}', '{{/x}}']                  || true
        ['', '{{#x}}', '{{a}}', '{{/x}}', ' ']         || true
        ['{{b}}', '{{#x}}', 'a', '{{/x}}']             || false
        ['{{#x}}', 'a', '{{/x}}', '{{b}}']             || false
        [['{{b}}', '{{#x}}'], 'a', ['{{/x}}']]         || false
        [['{{#x}}', '{{a}}'], ['{{c}}', '{{/x}}']]     || true
        [['{{#x}}'], ['{{/x}}', '{{b}}']]              || false
    }

    def 'a marker row holds only the marker when what else it holds is blank and nothing but text'() {
        given:
        XWPFDocument source = new XWPFDocument()
        XWPFTable table = source.createTable(1, 2)
        table.getRow(0).getCell(0).paragraphs[0].createRun().setText('{{#x}}')
        OpenedDocuments.appendToParagraph(table.getRow(0).getCell(1).paragraphs[0], raw)
        XWPFDocument document = open(OpenedDocuments.write(source))

        expect:
        WordParts.rowHoldsOnly(document.tables[0].getRow(0), paragraphWith(document, '{{#x}}')) == expected

        cleanup:
        source.close()
        document.close()

        where:
        raw                                                                                                               || expected
        '<w:bookmarkStart w:id="1" w:name="mark"/><w:proofErr w:type="spellStart"/><w:r><w:t> </w:t></w:r><w:bookmarkEnd w:id="1"/>' || true
        '<w:r><w:drawing/></w:r>'                                                                                         || false
        '<w:r><w:tab/></w:r>'                                                                                             || false
        '<w:hyperlink><w:r><w:t/></w:r></w:hyperlink>'                                                                    || false
    }

    def 'the wrappers of a body are built once however many extents are located in it'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('{{#x}}').paragraph('p').paragraph('{{/x}}').paragraph('{{#y}}').paragraph('q').paragraph('{{/y}}').build())
        Map<org.apache.poi.xwpf.usermodel.IBody, WordParagraphs.Wrappers> bodies = new IdentityHashMap()

        when:
        def first = WordParts.locate(new WordParts.Markers(paragraphWith(document, '{{#x}}'), paragraphWith(document, '{{/x}}')), bodies)
        WordParagraphs.Wrappers built = bodies.values().first()
        def second = WordParts.locate(new WordParts.Markers(paragraphWith(document, '{{#y}}'), paragraphWith(document, '{{/y}}')), bodies)

        then:
        verifyAll {
            bodies.size() == 1
            bodies.values().first().is(built)
            first.pieces()*.paragraph()*.text == ['p']
            second.pieces()*.paragraph()*.text == ['q']
        }

        cleanup:
        document.close()
    }

    def 'a nested table counts as blank only when all its paragraphs are blank'() {
        given:
        XWPFDocument document = open(nestedRowDocument(nestedText))

        expect:
        WordParts.rowHoldsOnly(document.tables[0].getRow(0), paragraphWith(document, '{{#x}}')) == expected

        cleanup:
        document.close()

        where:
        nestedText || expected
        ''         || true
        'inside'   || false
    }

    def 'a content control in a marker row is not blank'() {
        given:
        XWPFDocument source = new XWPFDocument()
        XWPFTable table = source.createTable(1, 2)
        table.getRow(0).getCell(0).paragraphs[0].createRun().setText('{{#x}}')
        table.getRow(0).getCell(1).getCTTc().addNewSdt().addNewSdtContent()
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        source.write(out)
        source.close()
        XWPFDocument document = open(out.toByteArray())

        expect:
        !WordParts.rowHoldsOnly(document.tables[0].getRow(0), paragraphWith(document, '{{#x}}'))

        cleanup:
        document.close()
    }

    def 'the paragraphs an extent owns include its marker paragraphs and every paragraph of its rows'() {
        given:
        XWPFDocument document = open(builder.build())

        expect:
        WordParts.owned(extentOf(document)).collect { new XWPFParagraph(it, document).text } == expected

        cleanup:
        document.close()

        where:
        builder                                                                                      || expected
        WordTemplateBuilder.template().paragraph('{{#x}}').paragraph('p').paragraph('{{/x}}')       || ['{{#x}}', 'p', '{{/x}}']
        WordTemplateBuilder.template().table([['{{#x}}', 'p', '{{/x}}']])                           || ['{{#x}}', 'p', '{{/x}}']
        WordTemplateBuilder.template().table([['H', ''], ['{{#x}}', ''], ['p', 'q'], ['{{/x}}', ''], ['T', '']]) || ['{{#x}}', '', 'p', 'q', '{{/x}}', '']
    }

    def 'the paragraphs an extent owns include those of tables and content controls between its markers'() {
        given:
        XWPFDocument source = open(WordTemplateBuilder.template().paragraph('{{#x}}').table([['t']]).paragraph('{{/x}}').build())
        OpenedDocuments.insertBefore(paragraphWith(source, '{{/x}}'), '<w:sdt><w:sdtContent><w:p><w:r><w:t>c</w:t></w:r></w:p></w:sdtContent></w:sdt><w:bookmarkStart w:id="1" w:name="mark"/>')
        XWPFDocument document = open(OpenedDocuments.write(source))

        expect:
        WordParts.owned(extentOf(document)).collect { new XWPFParagraph(it, document).text } == ['{{#x}}', 't', 'c', '{{/x}}']

        cleanup:
        source.close()
        document.close()
    }

    def 'the paragraphs between the markers are copied once per item before the end marker and the markers and prototypes are removed'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('a').paragraph('{{#x}}').paragraph('p').paragraph('q').paragraph('{{/x}}').paragraph('z').build())

        when:
        List<List<String>> calls = expand(document, 2)

        then:
        verifyAll {
            bodyTexts(document) == ['a', 'p', 'q', 'p', 'q', 'z']
            calls.size() == 4
            calls == [['p', 'p'], ['q', 'q'], ['p', 'p'], ['q', 'q']]
        }

        cleanup:
        document.close()
    }

    def 'a table between the markers is copied with its properties and rows once per item and its paragraphs are handed over in order'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('{{#x}}').table([['p', 'q'], ['r', 's']]).paragraph('t').paragraph('{{/x}}').build())
        shape(document.tables[0], changes)
        boolean hadProperties = document.tables[0].CTTbl.tblPr != null
        boolean hadGrid = document.tables[0].CTTbl.tblGrid != null

        when:
        List<List<String>> calls = expand(document, 2)

        then:
        verifyAll {
            tablesOf(document).size() == 2
            tablesOf(document)*.rows*.size() == [2, 2]
            tablesOf(document).every { (it.CTTbl.tblPr != null) == hadProperties }
            tablesOf(document).every { (it.CTTbl.tblGrid != null) == hadGrid }
            tablesOf(document)*.text == [tablesOf(document)[0].text, tablesOf(document)[0].text]
            bodyTexts(document) == ['t', 't']
            calls == (1..2).collectMany { [['p', 'p'], ['q', 'q'], ['r', 'r'], ['s', 's'], ['t', 't']] }
        }

        cleanup:
        document.close()

        where:
        changes << [[], ['withoutProperties'], ['withGrid'], ['withoutProperties', 'withGrid']]
    }

    def 'a content control between the markers is copied once per item and the original is removed'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('{{#x}}').paragraph('p').paragraph('{{/x}}').build())
        OpenedDocuments.insertContentControlBefore(paragraphWith(document, '{{/x}}'))
        XWPFDocument reopened = open(OpenedDocuments.write(document))

        when:
        List<List<String>> calls = expand(reopened, 3)

        then:
        verifyAll {
            reopened.document.body.sizeOfSdtArray() == 3
            bodyTexts(reopened) == ['p', 'p', 'p']
            calls == [['p', 'p'], ['', '']] * 3
        }

        cleanup:
        document.close()
        reopened.close()
    }

    def 'elements that are neither paragraphs nor tables nor content controls are copied once per item and the original is removed'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('{{#x}}').paragraph('p').paragraph('{{/x}}').build())
        OpenedDocuments.insertBefore(paragraphWith(document, '{{/x}}'), '<w:bookmarkStart w:id="1" w:name="mark"/>')
        XWPFDocument reopened = open(OpenedDocuments.write(document))

        when:
        List<List<String>> calls = expand(reopened, 2)

        then:
        verifyAll {
            reopened.document.body.sizeOfBookmarkStartArray() == 2
            bodyTexts(reopened) == ['p', 'p']
            calls == [['p', 'p']] * 2
        }

        cleanup:
        document.close()
        reopened.close()
    }

    def 'rows holding both markers are copied once per item and the original is removed'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().table([['H', '', ''], ['{{#x}}', 'p', '{{/x}}']]).build())

        when:
        expand(document, 3)
        XWPFDocument written = open(OpenedDocuments.write(document))

        then:
        written.tables[0].rows.collect { row -> row.tableCells*.text } == [['H', '', ''], ['{{#x}}', 'p', '{{/x}}'], ['{{#x}}', 'p', '{{/x}}'], ['{{#x}}', 'p', '{{/x}}']]

        cleanup:
        document.close()
        written.close()
    }

    def 'the rows between marker rows are copied once per item and the marker rows are removed'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().table([['H'], ['{{#x}}'], ['p'], ['q'], ['{{/x}}'], ['T']]).build())

        when:
        expand(document, 2)
        XWPFDocument written = open(OpenedDocuments.write(document))

        then:
        written.tables[0].rows.collect { row -> row.tableCells*.text } == [['H'], ['p'], ['q'], ['p'], ['q'], ['T']]

        cleanup:
        document.close()
        written.close()
    }

    def 'a part without items removes a table that held nothing else and leaves the other elements'() {
        given:
        XWPFDocument document = open(builder.build())

        when:
        expand(document, 0)

        then:
        verifyAll {
            document.document.body.sizeOfTblArray() == 0
            bodyTexts(document) == ['before', 'after']
        }

        cleanup:
        document.close()

        where:
        builder << [
            WordTemplateBuilder.template().paragraph('before').table([['{{#x}}'], ['p'], ['{{/x}}']]).paragraph('after'),
            WordTemplateBuilder.template().paragraph('before').table([['{{#x}}', 'p', '{{/x}}']]).paragraph('after')
        ]
    }

    def 'markers that are not siblings of one another, in that order, enclose nothing'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraph('{{#x}}').paragraph('p').paragraph('{{/x}}').build())
        XWPFParagraph start = paragraphWith(document, '{{#x}}')
        XWPFParagraph end = paragraphWith(document, '{{/x}}')
        if (inControl) {
            OpenedDocuments.insertBefore(end, '<w:sdt><w:sdtContent><w:p><w:r><w:t>{{/y}}</w:t></w:r></w:p></w:sdtContent></w:sdt>')
            end = paragraphWith(document, '{{/y}}')
        }

        expect:
        WordParts.locate(inControl ? new WordParts.Markers(start, end) : new WordParts.Markers(end, start), new IdentityHashMap()) == null

        cleanup:
        document.close()

        where:
        inControl << [true, false]
    }

    def 'two single-row parts of one table are each expanded where they stand'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().table([['{{#x}}', 'p', '{{/x}}'], ['{{#y}}', 'q', '{{/y}}']]).build())
        List<WordValues> values = items(document, 2)
        WordParts.Extent first = extentOf(document)
        WordParts.Extent second = WordParts.locate(new WordParts.Markers(paragraphWith(document, '{{#y}}'), paragraphWith(document, '{{/y}}')), new IdentityHashMap())

        when:
        WordParts.expand(first, values, { prototype, copy, item -> } as WordParts.Filler)
        WordParts.expand(second, values + values, { prototype, copy, item -> } as WordParts.Filler)
        XWPFDocument written = open(OpenedDocuments.write(document))

        then:
        written.tables[0].rows.collect { row -> row.tableCells*.text } == [['{{#x}}', 'p', '{{/x}}']] * 2 + [['{{#y}}', 'q', '{{/y}}']] * 4

        cleanup:
        document.close()
        written?.close()
    }

    @Timeout(60)
    def 'a single-row part of fifty thousand items is written in order in one pass'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().table([['H', '', ''], ['{{#x}}', 'p', '{{/x}}']]).build())

        when:
        expand(document, 50_000)

        then:
        def rows = document.document.body.getTblArray(0).trArray
        verifyAll {
            rows.length == 50_001
            rows[0].xmlText().contains('>H<')
            rows[50_000].xmlText().contains('>p<')
            rows.drop(1).every { it.xmlText().contains('{{#x}}') }
        }

        cleanup:
        document.close()
    }
}
