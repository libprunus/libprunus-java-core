package org.libprunus.document.word

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFRelation
import org.apache.xmlbeans.XmlObject
import org.libprunus.document.template.TemplateRefusal
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.word.fixture.FillRun
import org.libprunus.document.word.fixture.Locations
import org.libprunus.document.word.fixture.OpenedDocuments
import org.libprunus.document.word.fixture.PartValues
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordRefusalBuilder
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTHyperlink
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTR
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSdtContentRun
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSdtRun
import spock.lang.Specification

class WordFillingIntegrationSpec extends Specification {

    private static byte[] templateOf(List<List<Object>> paragraphs) {
        XWPFDocument document = new XWPFDocument()
        paragraphs.each { List<Object> pieces -> fill(document.createParagraph().CTP, pieces) }
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        document.write(out)
        document.close()
        out.toByteArray()
    }

    private static void fill(Object container, List<Object> pieces) {
        pieces.each { Object piece ->
            if (piece instanceof List) {
                CTSdtContentRun content = container.addNewSdt().addNewSdtContent()
                fill(content, piece)
            } else {
                container.addNewR().addNewT().setStringValue(piece as String)
            }
        }
    }

    private static List<String> sequenceOf(CTP paragraph) {
        WordParagraphs.childrenOf(paragraph).collect { XmlObject child -> describe(child) }
    }

    private static String describe(XmlObject child) {
        if (child instanceof CTR) {
            return child.getTArray()*.stringValue.join()
        }
        if (child instanceof CTHyperlink) {
            return '<' + WordParagraphs.childrenOf(child).collect { describe(it) }.join('|') + '>@' + child.anchor
        }
        if (child instanceof CTSdtRun) {
            return '[' + WordParagraphs.childrenOf(child.sdtContent).collect { describe(it) }.join('|') + ']'
        }
        child.class.simpleName
    }

    private static byte[] fillIt(byte[] template, TemplateValues values, Map limits = [:]) {
        runOf(template, values, limits).bytes
    }

    private static FillRun runOf(byte[] template, TemplateValues values, Map limits = [:]) {
        FillRun.of(template, values, WordLimitsBuilder.limits(limits))
    }

    private static List<List<String>> sequencesOf(byte[] docx) {
        new XWPFDocument(new ByteArrayInputStream(docx)).withCloseable { XWPFDocument document ->
            document.paragraphs.collect { XWPFParagraph paragraph -> sequenceOf(paragraph.CTP) }
        }
    }

    def 'text before and after an inline content control keeps its place around the control while its placeholders are filled'() {
        given:
        byte[] template = templateOf([['Dear {{a}} ', ['{{b}}'], ' and {{c}}!']])

        when:
        byte[] result = fillIt(template, TemplateValues.builder().text('a', 'Alpha').text('b', 'Beta').text('c', 'Zed').build())

        then:
        sequencesOf(result) == [['Dear ', 'Alpha', ' ', '[Beta]', ' and ', 'Zed', '!']]
    }

    def 'a control nested in a control and a control with several runs are filled in place'() {
        given:
        byte[] template = templateOf([['x', ['a {{a}}', ['{{b}}'], ' z {{a}}'], 'y']])

        when:
        byte[] result = fillIt(template, TemplateValues.builder().text('a', 'Alpha').text('b', 'Beta').build())

        then:
        sequencesOf(result) == [['x', '[a |Alpha|[Beta]| z |Alpha]', 'y']]
    }

    def 'a paragraph with an inline control is copied once per part item with the control filled from each item'() {
        given:
        byte[] template = templateOf([['{{#group}}'], ['Name ', ['{{name}}'], ' amount {{amount}}'], ['{{/group}}']])

        when:
        byte[] result = fillIt(template, TemplateValues.builder().part('group', [PartValues.group('Alpha', '3'), PartValues.group('Beta', '5')]).build())

        then:
        sequencesOf(result) == [['Name ', '[Alpha]', ' amount ', '3'], ['Name ', '[Beta]', ' amount ', '5']]
    }

    def 'a markdown value with blocks is returned as not alone beside an inline control and inside one'() {
        when:
        FillRun run = runOf(templateOf([template]), TemplateValues.builder().markdown('note', '# Title\n\ntext').build())

        then:
        verifyAll {
            run.result == new WordFill.Unfilled(WordValueRefusal.BLOCKS_NOT_ALONE, 'note')
            run.bytes.length == 0
        }

        where:
        template << [['{{note}}', ['control']], ['text', ['{{note}}']]]
    }

    def 'a markdown value with blocks is returned as not alone beside text on either side or beside another placeholder'() {
        given:
        def values = TemplateValues.builder().markdown('note', '# Title')
        if (pieces.contains('{{other}}')) {
            values.text('other', 'x')
        }

        when:
        FillRun run = runOf(templateOf([pieces]), values.build())

        then:
        verifyAll {
            run.result == new WordFill.Unfilled(WordValueRefusal.BLOCKS_NOT_ALONE, 'note')
            run.bytes.length == 0
        }

        where:
        pieces << [['before ', '{{note}}'], ['{{note}}', ' after'], ['{{note}}', '{{other}}']]
    }

    def 'a markdown value with blocks beside blank text on both sides is filled'() {
        when:
        FillRun run = runOf(templateOf([[' ', '{{note}}', ' ']]), TemplateValues.builder().markdown('note', '# Title').build())

        then:
        WordReadback result = run.readback()
        verifyAll {
            run.result == new WordFill.Filled()
            result.bodyTexts() == ['Title']
            result.bodyStyleNames() == ['heading 1']
        }
    }

    def 'values past the item limit are returned naming the part that takes them over and nothing is written'() {
        given:
        byte[] template = templateOf([['{{#group}}'], ['{{name}}'], ['{{/group}}'], ['{{#batch}}'], ['{{name}}'], ['{{/batch}}']])

        when:
        FillRun run = runOf(template, TemplateValues.builder().part('group', [PartValues.named('a'), PartValues.named('b')]).part('batch', [PartValues.named('x'), PartValues.named('y')]).build(), [maximumItems: 3])

        then:
        verifyAll {
            run.result == new WordFill.Unfilled(WordValueRefusal.TOO_MANY_ITEMS, 'batch')
            run.bytes.length == 0
        }
    }

    def 'a part that occurs twice in the template counts its items once per occurrence against the item limit'() {
        given:
        byte[] template = templateOf([['{{#group}}'], ['{{name}}'], ['{{/group}}'], ['{{#group}}'], ['{{name}}'], ['{{/group}}']])
        TemplateValues values = TemplateValues.builder().part('group', [PartValues.named('a'), PartValues.named('b')]).build()

        when:
        FillRun refused = runOf(template, values, [maximumItems: 3])
        FillRun filled = runOf(template, values, [maximumItems: 4])

        then:
        verifyAll {
            refused.result == new WordFill.Unfilled(WordValueRefusal.TOO_MANY_ITEMS, 'group')
            refused.bytes.length == 0
            filled.result == new WordFill.Filled()
            sequencesOf(filled.bytes)*.join() == ['a', 'b', 'a', 'b']
        }
    }

    def 'values exactly at the item limit are filled'() {
        given:
        byte[] template = templateOf([['{{#group}}'], ['{{name}}'], ['{{/group}}'], ['{{#batch}}'], ['{{name}}'], ['{{/batch}}']])

        when:
        byte[] result = fillIt(template, TemplateValues.builder().part('group', [PartValues.named('a'), PartValues.named('b')]).part('batch', [PartValues.named('x'), PartValues.named('y')]).build(), [maximumItems: 4])

        then:
        sequencesOf(result)*.join() == ['a', 'b', 'x', 'y']
    }

    def 'a marker in a container the library does not walk is returned as misplaced at its paragraph and nothing is written'() {
        given:
        XWPFDocument source = new XWPFDocument()
        source.createParagraph().createRun().setText('first')
        XWPFParagraph paragraph = source.createParagraph()
        OpenedDocuments.appendToParagraph(paragraph, '<w:ins w:id="1"><w:r><w:t>{{a}}</w:t></w:r></w:ins>')
        byte[] template = OpenedDocuments.write(source)
        source.close()

        when:
        FillRun run = runOf(template, TemplateValues.builder().build())

        then:
        verifyAll {
            run.result == new WordFill.Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, Locations.body(2))
            run.bytes.length == 0
        }
    }

    private static byte[] linkTemplate(String before, String linkRuns, String after) {
        XWPFDocument document = new XWPFDocument()
        XWPFParagraph paragraph = document.createParagraph()
        OpenedDocuments.appendToParagraph(paragraph, "<w:r><w:t>${before}</w:t></w:r><w:hyperlink w:anchor=\"top\">${linkRuns}</w:hyperlink><w:r><w:t>${after}</w:t></w:r>".toString())
        byte[] bytes = OpenedDocuments.write(document)
        document.close()
        bytes
    }

    private static String linkRun(String text) {
        "<w:r><w:t>${text}</w:t></w:r>".toString()
    }

    def 'a marker filling a whole run of a hyperlink stays inside the link and the link keeps its anchor'() {
        when:
        byte[] result = fillIt(linkTemplate('A ', linkRun('{{name}}'), ' Z'), TemplateValues.builder().text('name', 'Alpha').build())

        then:
        sequencesOf(result) == [['A ', '<Alpha>@top', ' Z']]
    }

    def 'a marker inside the text of one hyperlink run keeps the text around it in the link and in order'() {
        when:
        byte[] result = fillIt(linkTemplate('A ', linkRun('see {{name}} now'), ' Z'), TemplateValues.builder().text('name', 'Alpha').build())

        then:
        sequencesOf(result) == [['A ', '<see |Alpha| now>@top', ' Z']]
    }

    def 'a marker split across two runs of one hyperlink is filled inside the link'() {
        when:
        byte[] result = fillIt(linkTemplate('A ', linkRun('see {{na') + linkRun('me}} now'), ' Z'), TemplateValues.builder().text('name', 'Alpha').build())

        then:
        sequencesOf(result) == [['A ', '<see |Alpha| now>@top', ' Z']]
    }

    def 'paragraphs with a hyperlink are copied per part item with the link and its marker filled for each item'() {
        given:
        byte[] template = templateOf([['{{#group}}'], ['Name ']])
        XWPFDocument source = new XWPFDocument(new ByteArrayInputStream(template))
        OpenedDocuments.appendToParagraph(source.paragraphs[1], "<w:hyperlink w:anchor=\"top\">${linkRun('{{name}}')}</w:hyperlink>".toString())
        source.createParagraph().createRun().setText('{{/group}}')
        byte[] linked = OpenedDocuments.write(source)
        source.close()

        when:
        byte[] result = fillIt(linked, TemplateValues.builder().part('group', [PartValues.named('Alpha'), PartValues.named('Beta')]).build())

        then:
        sequencesOf(result) == [['Name ', '<Alpha>@top'], ['Name ', '<Beta>@top']]
    }

    def 'a marker whose text crosses the boundary of a hyperlink is refused as unclosed'() {
        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(linkTemplate('x {{na', linkRun('me}} y'), 'z')), WordLimitsBuilder.limits())

        then:
        result == new WordRefusalBuilder().reason(TemplateRefusal.UNCLOSED_MARKER).location(Locations.body(1)).inspection()
    }

    def 'a part marker inside a hyperlink is misplaced at the paragraph of the link'() {
        when:
        WordInspection result = WordTemplates.inspect(new ByteArrayInputStream(linkTemplate('x', linkRun('{{#part}}'), 'z')), WordLimitsBuilder.limits())

        then:
        result == new WordInspection.Misplaced(WordPlacementRefusal.PART_SPANS_CONTAINERS, Locations.body(1))
    }

    def 'a markdown value with blocks is returned as not alone inside a hyperlink'() {
        when:
        FillRun run = runOf(linkTemplate('x', linkRun('{{note}}'), 'z'), TemplateValues.builder().markdown('note', '# Title\n\ntext').build())

        then:
        verifyAll {
            run.result == new WordFill.Unfilled(WordValueRefusal.BLOCKS_NOT_ALONE, 'note')
            run.bytes.length == 0
        }
    }

    def 'an inline markdown value in a hyperlink writes its own link as its words only, adds no relationship and keeps the emphasis'() {
        when:
        byte[] result = fillIt(linkTemplate('A ', linkRun('{{note}}'), ' Z'), TemplateValues.builder().markdown('note', 'see [docs](https://example.org) *now*').build())

        then:
        XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(result))
        CTP paragraph = document.paragraphs[0].CTP
        String linkXml = paragraph.getHyperlinkArray(0).xmlText()
        verifyAll {
            paragraph.sizeOfHyperlinkArray() == 1
            paragraph.getHyperlinkArray(0).anchor == 'top'
            paragraph.getHyperlinkArray(0).getRArray()*.getTArray()*.stringValue.flatten().join() == 'see docs now'
            linkXml.contains('<w:i w:val="on"/>')
            !linkXml.contains('<w:hyperlink')
            document.packagePart.getRelationshipsByType(XWPFRelation.HYPERLINK.relation).size() == 0
        }

        cleanup:
        document?.close()
    }
}
