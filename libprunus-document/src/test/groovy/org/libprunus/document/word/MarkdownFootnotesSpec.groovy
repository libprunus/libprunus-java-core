package org.libprunus.document.word

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFFootnote
import org.libprunus.document.word.fixture.WordLimitsBuilder
import spock.lang.Specification

class MarkdownFootnotesSpec extends Specification {

    private XWPFDocument document = new XWPFDocument()

    def cleanup() {
        document.close()
    }

    private MarkdownFootnotes footnotesOf(String markdown) {
        MarkdownValues markdownValues = new MarkdownValues(document, WordLimitsBuilder.limits())
        MarkdownParse.Parsed parsed = markdownValues.parse(new NamedValue('note', markdown))
        parsed.markdown().notes.footnotes
    }

    private static List<String> paragraphTexts(XWPFFootnote footnote) {
        footnote.CTFtnEdn.PList.collect { new org.apache.poi.xwpf.usermodel.XWPFParagraph(it, footnote).text.trim() }
    }

    def 'the footnote written for a label holds the blocks of its definition after the mark and its id is returned'() {
        given:
        MarkdownFootnotes footnotes = footnotesOf('x[^a]\n\n[^a]: First.\n\n    Second.')

        when:
        BigInteger id = footnotes.write('a')

        then:
        verifyAll {
            id == 1G
            document.footnotes.size() == 1
            paragraphTexts(document.footnotes[0]) == ['First.', 'Second.']
        }
    }

    def 'a label is found whatever its case and each write is a footnote of its own'() {
        given:
        MarkdownFootnotes footnotes = footnotesOf('x[^Ab] y[^aB]\n\n[^ab]: Note.')

        when:
        List<BigInteger> ids = [footnotes.write('Ab'), footnotes.write('aB')]

        then:
        verifyAll {
            ids == [1G, 2G]
            document.footnotes.collect { paragraphTexts(it) } == [['Note.'], ['Note.']]
        }
    }

    def 'a reference met inside the definition is written as its source text and makes no footnote of its own'() {
        given:
        MarkdownFootnotes footnotes = footnotesOf('x[^a]\n\n[^a]: See[^b].\n\n[^b]: Other.')

        when:
        footnotes.write('a')

        then:
        verifyAll {
            document.footnotes.size() == 1
            paragraphTexts(document.footnotes[0]) == ['See[^b].']
        }
    }

    def 'a definition without content is a footnote that holds only its mark'() {
        given:
        MarkdownFootnotes footnotes = footnotesOf('x[^a]\n\n[^a]:')

        when:
        footnotes.write('a')

        then:
        verifyAll {
            document.footnotes.size() == 1
            paragraphTexts(document.footnotes[0]) == ['']
        }
    }
}
