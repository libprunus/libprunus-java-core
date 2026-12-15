package org.libprunus.document.word.template

import static org.libprunus.document.word.fixture.OpenedDocuments.childrenOf
import static org.libprunus.document.word.fixture.OpenedDocuments.paragraphOfRuns
import static org.libprunus.document.word.fixture.OpenedDocuments.preservation

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFRun
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTR
import spock.lang.Specification

class WordRunTextSpec extends Specification {

    private final XWPFDocument document = new XWPFDocument()

    def cleanup() {
        document.close()
    }

    def 'the text of a paragraph is the text elements of its runs in order and each run starts where the previous ends'() {
        given:
        XWPFParagraph paragraph = paragraphOfRuns(document, runs)

        when:
        WordRunText.Spans spans = WordRunText.spans(paragraph.runs)

        then:
        verifyAll {
            spans.text() == expectedText
            spans.starts() == expectedStarts as int[]
        }

        where:
        runs                                                        || expectedText | expectedStarts
        []                                                          || ''           | [0]
        ['<w:t>ab</w:t>', '<w:t>cde</w:t>']                         || 'abcde'      | [0, 2, 5]
        ['<w:t>ab</w:t><w:tab/><w:t>cd</w:t>', '<w:tab/>']          || 'abcd'       | [0, 4, 4]
        ['<w:br/>', '<w:t>x</w:t>']                                 || 'x'          | [0, 0, 1]
    }

    def 'cutting a run at its offsets gives one fragment per stretch that keeps the formatting and sends a non-text element at an offset to the fragment that ends there'() {
        given:
        XWPFParagraph paragraph = paragraphOfRuns(document, ['<w:rPr><w:b/></w:rPr>' + children, '<w:t>next</w:t>'])

        when:
        List<CTR> fragments = WordRunText.cut(paragraph.runs[0].CTR, offsets as int[])
        List<XWPFRun> runs = new XWPFParagraph(paragraph.CTP, document).runs

        then:
        verifyAll {
            runs.size() == expected.size() + 1
            fragments.size() == expected.size()
            fragments.indexed().every { index, fragment -> runs[index].CTR.is(fragment) }
            runs[0..<expected.size()].collect { childrenOf(it) } == expected.collect { ['rPr'] + it }
            runs[0..<expected.size()].every { it.bold }
            childrenOf(runs.last()) == ['t:next']
        }

        where:
        children                                                     | offsets || expected
        '<w:t>abcd</w:t>'                                            | [1]     || [['t:a'], ['t:bcd']]
        '<w:t>abc</w:t><w:tab/><w:t>def</w:t>'                       | [2]     || [['t:ab'], ['t:c', 'tab', 't:def']]
        '<w:t>abc</w:t><w:tab/><w:t>def</w:t>'                       | [3]     || [['t:abc', 'tab'], ['t:def']]
        '<w:t>abc</w:t><w:tab/><w:t>def</w:t>'                       | [4]     || [['t:abc', 'tab', 't:d'], ['t:ef']]
        '<w:tab/><w:t>abc</w:t>'                                     | [1]     || [['tab', 't:a'], ['t:bc']]
        '<w:delText>xyz</w:delText><w:t>abc</w:t>'                   | [1]     || [['delText', 't:a'], ['t:bc']]
        '<w:t>abc</w:t><w:instrText>xyz</w:instrText><w:t>def</w:t>' | [4]     || [['t:abc', 'instrText', 't:d'], ['t:ef']]
        '<w:t>abcdef</w:t>'                                          | [2, 4]  || [['t:ab'], ['t:cd'], ['t:ef']]
        '<w:t>ab</w:t><w:t>cd</w:t>'                                 | [1, 3]  || [['t:a'], ['t:b', 't:c'], ['t:d']]
        '<w:t>ab</w:t><w:t/><w:t>cd</w:t>'                           | [2]     || [['t:ab', 't:'], ['t:cd']]
        '<w:tab/><w:t>abc</w:t>'                                     | [0]     || [['tab'], ['t:abc']]
        '<w:tab/><w:t>abcd</w:t>'                                    | [0, 2]  || [['tab'], ['t:ab'], ['t:cd']]
        '<w:t>abc</w:t>'                                             | []      || [['t:abc']]
    }

    def 'a run starts with content when something other than properties, a rendered page break or empty text comes before its text'() {
        given:
        XWPFRun run = paragraphOfRuns(document, [children]).runs[0]

        expect:
        WordRunText.startsWithContent(run.CTR) == expected

        where:
        children                                                || expected
        '<w:t>a</w:t>'                                          || false
        '<w:tab/><w:t>a</w:t>'                                  || true
        '<w:rPr/><w:lastRenderedPageBreak/><w:tab/>'            || true
        '<w:t/><w:tab/>'                                        || true
        '<w:rPr/><w:t>a</w:t><w:tab/>'                          || false
        '<w:t/>'                                                || false
        ''                                                      || false
    }

    def 'removing the text of a fragment removes the fragment unless a child other than its properties is left'() {
        given:
        XWPFParagraph paragraph = paragraphOfRuns(document, ['<w:rPr><w:b/></w:rPr>' + children, '<w:t>next</w:t>'])

        when:
        WordRunText.removeText(paragraph.runs[0].CTR)
        List<XWPFRun> after = new XWPFParagraph(paragraph.CTP, document).runs

        then:
        after.collect { childrenOf(it) } == expected

        where:
        children                                                         || expected
        '<w:t>abc</w:t>'                                                 || [['t:next']]
        '<w:lastRenderedPageBreak/><w:t>abc</w:t>'                       || [['t:next']]
        '<w:t>abc</w:t><w:br/>'                                          || [['rPr', 'br'], ['t:next']]
        '<w:tab/><w:t>abc</w:t><w:t>d</w:t>'                             || [['rPr', 'tab'], ['t:next']]
    }

    def 'a text element cut is marked as preserved on both sides so no space is lost and one left whole is left as it is'() {
        given:
        XWPFParagraph paragraph = paragraphOfRuns(document, ['<w:t>ab cd</w:t>', '<w:t>ef</w:t>'])

        when:
        WordRunText.cut(paragraph.runs[0].CTR, [3] as int[])
        WordRunText.cut(paragraph.runs[1].CTR, [] as int[])
        List<XWPFRun> runs = new XWPFParagraph(paragraph.CTP, document).runs

        then:
        verifyAll {
            preservation(runs[0], 0) == 'preserve'
            preservation(runs[1], 0) == 'preserve'
            preservation(runs[2], 0) != 'preserve'
            childrenOf(runs[0]) == ['t:ab ']
        }
    }

    def 'text appended to a run keeps its line breaks in order whatever the line ending is'() {
        given:
        XWPFRun run = paragraphOfRuns(document, ['']).runs[0]

        when:
        WordRunText.appendText(run.CTR, text)

        then:
        childrenOf(run) == expected

        where:
        text      || expected
        ''        || []
        'ab'      || ['t:ab']
        'a\nb'    || ['t:a', 'br', 't:b']
        'a\r\nb'  || ['t:a', 'br', 't:b']
        'a\rb'    || ['t:a', 'br', 't:b']
        'a\n\nb'  || ['t:a', 'br', 'br', 't:b']
        'a\r\rb'  || ['t:a', 'br', 'br', 't:b']
        '\na\n'   || ['br', 't:a', 'br']
        'a\r'     || ['t:a', 'br']
    }

    def 'text with leading or trailing spaces is marked as preserved so Word keeps the spaces'() {
        given:
        XWPFRun run = paragraphOfRuns(document, ['']).runs[0]

        when:
        WordRunText.appendText(run.CTR, ' a ')

        then:
        preservation(run, 0) == 'preserve'
    }
}
