package org.libprunus.document.word.template

import static org.libprunus.document.word.fixture.OpenedDocuments.childrenOf
import static org.libprunus.document.word.fixture.OpenedDocuments.paragraphOfRuns

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFRun
import org.libprunus.document.template.syntax.TemplateScan
import org.libprunus.document.template.syntax.TemplateScanner
import org.libprunus.document.template.syntax.TemplateSegment
import org.libprunus.document.word.structure.content.WordParagraphs
import spock.lang.Specification

class WordPlaceholdersSpec extends Specification {

    private final XWPFDocument document = new XWPFDocument()

    def cleanup() {
        document.close()
    }

    private static List<TemplateSegment> segmentsOf(String text) {
        (TemplateScanner.scan(text) as TemplateScan.Scanned).segments()
    }

    private static List<WordPlaceholders.Edit> editsOf(List<List<Object>> rows) {
        rows.collect { List<Object> row ->
            new WordPlaceholders.Edit(new WordPlaceholders.Span(row[0] as int, row[1] as int), new WordValues.Plain(row[2] as String ?: ''))
        }
    }

    private List<XWPFRun> reread(XWPFParagraph paragraph) {
        new XWPFParagraph(paragraph.CTP, document).runs
    }

    private XWPFParagraph paragraphOf(List<String> texts) {
        paragraphOfRuns(document, texts.collect { "<w:t>${it}</w:t>".toString() })
    }

    def 'slots list each marker and the backslash of each escaped opening brace pair'() {
        given:
        String text = 'a \\{{x}} {{y}} \\ \\{{z \\{{ b'

        when:
        List<WordPlaceholders.Slot> slots = WordPlaceholders.slots(text, segmentsOf(text))

        then:
        verifyAll {
            slots.size() == 4
            slots[0] == new WordPlaceholders.Escape(2)
            slots[1] instanceof WordPlaceholders.Placeholder
            slots[1].marker().name() == 'y'
            slots[2] == new WordPlaceholders.Escape(17)
            slots[3] == new WordPlaceholders.Escape(22)
        }
    }

    def 'a paragraph with no marker and no escape has no slot'() {
        given:
        String text = 'a backslash \\ and { braces } stay'

        expect:
        WordPlaceholders.slots(text, segmentsOf(text)).isEmpty()
    }

    def 'edits replace the stretches they name wherever run boundaries fall and the rest of the text is unchanged'() {
        given:
        XWPFParagraph paragraph = paragraphOf(runs)
        WordRunText.Spans spans = WordRunText.spans(paragraph.runs)

        when:
        WordPlaceholders.apply(paragraph, spans.starts(), editsOf(edits), WordParagraphs.Container.FLOW)
        List<XWPFRun> after = reread(paragraph)

        then:
        verifyAll {
            WordRunText.spans(after).text() == expected
            after.every { !it.text().isEmpty() }
        }

        where:
        runs               | edits                        || expected
        ['abcdef']         | [[2, 4, 'XY']]               || 'abXYef'
        ['abc', 'def']     | [[1, 5, '-']]                || 'a-f'
        ['abc', 'def']     | [[0, 3, 'X']]                || 'Xdef'
        ['abc', 'def']     | [[3, 6, '']]                 || 'abc'
        ['{{a}}{{b}}']     | [[0, 5, '1'], [5, 10, '2']]  || '12'
        ['ab', 'cd', 'ef'] | [[1, 5, null]]               || 'af'
        ['abcd']           | [[0, 1, null], [3, 4, null]] || 'bc'
        ['a', 'b', 'c']    | [[0, 1, 'x'], [2, 3, 'z']]   || 'xbz'
        ['ab', 'cd']       | [[1, 3, 'line1\nline2']]     || 'aline1line2d'
    }

    def 'the replacement takes the formatting of the run where the replaced stretch starts'() {
        given:
        XWPFParagraph paragraph = paragraphOfRuns(document, [
            '<w:rPr><w:b/></w:rPr><w:t>ab</w:t>',
            '<w:rPr><w:i/></w:rPr><w:t>cd</w:t>'
        ])
        WordRunText.Spans spans = WordRunText.spans(paragraph.runs)

        when:
        WordPlaceholders.apply(paragraph, spans.starts(), editsOf([[1, 3, 'X']]), WordParagraphs.Container.FLOW)
        List<XWPFRun> after = reread(paragraph)

        then:
        verifyAll {
            after*.text() == ['a', 'X', 'd']
            after*.bold == [true, true, false]
            after*.italic == [false, false, true]
        }
    }

    def 'a replacement takes no formatting from a replaced run that has none'() {
        given:
        XWPFParagraph paragraph = paragraphOf(['ab'])

        when:
        WordPlaceholders.apply(paragraph, WordRunText.spans(paragraph.runs).starts(), editsOf([[0, 1, 'X']]), WordParagraphs.Container.FLOW)
        List<XWPFRun> after = reread(paragraph)

        then:
        verifyAll {
            after*.text() == ['X', 'b']
            !after[0].CTR.isSetRPr()
        }
    }

    def 'a very large number of edits in one paragraph are applied in order'() {
        given:
        XWPFParagraph paragraph = paragraphOf(['ab' * 10_000])
        List<List<Object>> edits = (0..<10_000).collect { [it * 2, it * 2 + 1, 'X'] }

        when:
        WordPlaceholders.apply(paragraph, WordRunText.spans(paragraph.runs).starts(), editsOf(edits), WordParagraphs.Container.FLOW)

        then:
        WordRunText.spans(reread(paragraph)).text() == 'Xb' * 10_000
    }

    def 'a placeholder encloses content only when a run child other than text, properties or a rendered page break lies strictly inside its span'() {
        given:
        XWPFParagraph paragraph = paragraphOfRuns(document, runs)
        WordRunText.Spans spans = WordRunText.spans(paragraph.runs)

        expect:
        WordPlaceholders.enclosesContent(paragraph.runs, spans.starts(), WordPlaceholders.slots(spans.text(), segmentsOf(spans.text()))) == expected

        where:
        runs                                                                            || expected
        ['<w:t>{{na</w:t>', '<w:tab/>', '<w:t>me}}</w:t>']                              || true
        ['<w:t>{{na</w:t><w:br/><w:t>me}}</w:t>']                                       || true
        ['<w:t>{{na</w:t>', '<w:drawing/>', '<w:t>me}}</w:t>']                          || true
        ['<w:t>{{na</w:t>', '<w:fldChar w:fldCharType="begin"/>', '<w:t>me}}</w:t>']    || true
        ['<w:t>{{na</w:t>', '<w:footnoteReference w:id="2"/>', '<w:t>me}}</w:t>']       || true
        ['<w:t>{{na</w:t>', '<w:instrText>x</w:instrText>', '<w:t>me}}</w:t>']          || true
        ['<w:t>{{a}} {{b</w:t>', '<w:tab/>', '<w:t>}}</w:t>']                           || true
        ['<w:t>{{na</w:t>', '<w:lastRenderedPageBreak/>', '<w:t>me}}</w:t>']            || false
        ['<w:t>{{na</w:t>', '<w:rPr/>', '<w:t>me}}</w:t>']                              || false
        ['<w:t>a</w:t><w:tab/><w:t>{{name}}</w:t>']                                     || false
        ['<w:t>{{name}}</w:t><w:tab/><w:t>b</w:t>']                                     || false
        ['<w:t>{{a}}</w:t>', '<w:tab/>', '<w:t>{{b}}</w:t>']                            || false
        ['<w:tab/><w:t>{{name}}</w:t>', '<w:tab/>']                                     || false
        ['<w:t>plain</w:t>', '<w:tab/>']                                                || false
    }

    def 'what lies beside a replaced span in the same run is kept and stays on its side of the replacement'() {
        given:
        XWPFParagraph paragraph = paragraphOfRuns(document, [children])

        when:
        WordPlaceholders.apply(paragraph, WordRunText.spans(paragraph.runs).starts(), editsOf(edits), WordParagraphs.Container.FLOW)
        List<XWPFRun> after = reread(paragraph)

        then:
        verifyAll {
            after.collect { childrenOf(it) } == expected
            WordRunText.spans(after).text() == text
        }

        where:
        children                                              | edits                   || expected                                  | text
        '<w:t>x AB</w:t><w:br/>'                              | [[2, 4, 'V']]           || [['t:x '], ['t:V'], ['br']]               | 'x V'
        '<w:tab/><w:t>AB cd</w:t>'                            | [[0, 2, 'V']]           || [['tab'], ['t:V'], ['t: cd']]             | 'V cd'
        '<w:t>a</w:t><w:tab/><w:t>BC</w:t>'                   | [[1, 3, 'V']]           || [['t:a', 'tab'], ['t:V']]                 | 'aV'
        '<w:t>AB</w:t><w:tab/><w:t>CD</w:t>'                  | [[0, 2, '1'], [2, 4, '2']] || [['t:1'], ['tab'], ['t:2']]            | '12'
        '<w:t>AB</w:t><w:tab/>'                               | [[0, 2, '']]            || [['tab']]                                | ''
        '<w:tab/><w:t>AB</w:t><w:tab/>'                       | [[0, 2, 'V']]           || [['tab'], ['t:V'], ['tab']]               | 'V'
    }

    def 'a rendered page break inside a replaced span goes with the span'() {
        given:
        XWPFParagraph paragraph = paragraphOfRuns(document, ['<w:t>A{{</w:t>', '<w:lastRenderedPageBreak/><w:t>x}}</w:t>'])

        when:
        WordPlaceholders.apply(paragraph, WordRunText.spans(paragraph.runs).starts(), editsOf([[1, 6, 'V']]), WordParagraphs.Container.FLOW)

        then:
        reread(paragraph).collect { childrenOf(it) } == [['t:A'], ['t:V']]
    }
}
