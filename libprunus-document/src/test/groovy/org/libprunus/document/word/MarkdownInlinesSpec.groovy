package org.libprunus.document.word

import org.apache.poi.openxml4j.opc.TargetMode
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.commonmark.node.Node
import org.libprunus.document.word.fixture.OpenedDocuments
import org.libprunus.document.word.fixture.WordLimitsBuilder
import spock.lang.Specification

class MarkdownInlinesSpec extends Specification {

    private XWPFDocument document = new XWPFDocument()
    private MarkdownValues markdownValues = new MarkdownValues(document, WordLimitsBuilder.limits())

    def cleanup() {
        document.close()
    }

    private Node paragraphOf(String markdown) {
        markdownValues.parse(new NamedValue('note', markdown)).markdown().tree.firstChild
    }

    private MarkdownInlines appendingTo(XWPFParagraph paragraph) {
        new MarkdownInlines(markdownValues.styles(), new MarkdownRuns.Appending(paragraph), new MarkdownNotes.Inside())
    }

    private static List<String> relationshipTargets(XWPFDocument target) {
        target.packagePart.relationships.findAll { it.targetMode == TargetMode.EXTERNAL }.collect { it.targetURI.toString() }
    }

    def 'an inline of a kind the renderer does not know is refused naming its class and writes no run'() {
        given:
        XWPFParagraph paragraph = document.createParagraph()
        MarkdownInlines inlines = appendingTo(paragraph)
        Node unknown = new Node() {
            @Override
            void accept(org.commonmark.node.Visitor visitor) {}
        }

        when:
        inlines.enter(unknown)

        then:
        IllegalStateException refusal = thrown()
        verifyAll {
            refusal.message == 'Unsupported Markdown inline: ' + unknown.getClass().name
            paragraph.runs.isEmpty()
        }
    }

    def 'a footnote reference met where no footnote can be written stays text as it was written'() {
        given:
        XWPFParagraph paragraph = document.createParagraph()
        Node tree = paragraphOf('Alpha[^1] beta.\n\n[^1]: Note.')

        when:
        appendingTo(paragraph).render(tree)

        then:
        verifyAll {
            paragraph.text == 'Alpha[^1] beta.'
            document.footnotes.isEmpty()
        }
    }

    def 'a link without a destination is its words and no hyperlink'() {
        given:
        XWPFParagraph paragraph = document.createParagraph()

        when:
        appendingTo(paragraph).render(paragraphOf('See [words]() now'))

        then:
        verifyAll {
            paragraph.text == 'See words now'
            paragraph.runs.size() == 1
            paragraph.CTP.sizeOfHyperlinkArray() == 0
            relationshipTargets(document).isEmpty()
        }
    }

    def 'a link with a title is a hyperlink with its tooltip and a link without a title has none'() {
        given:
        XWPFParagraph paragraph = document.createParagraph()

        when:
        appendingTo(paragraph).render(paragraphOf('[a](https://example.org/a "tip") [b](https://example.org/b)'))

        then:
        verifyAll {
            paragraph.CTP.hyperlinkList*.tooltip == ['tip', null]
            paragraph.CTP.hyperlinkList.collect { it.RList*.TList.flatten()*.stringValue.join('') } == ['a', 'b']
            relationshipTargets(document) == ['https://example.org/a', 'https://example.org/b']
        }
    }

    def 'a link written where a hyperlink cannot be nested is its words and adds no relationship'() {
        given:
        XWPFParagraph paragraph = OpenedDocuments.paragraphOfRuns(document, ['<w:t>anchor</w:t>'])
        Node tree = paragraphOf('[inner](https://example.org/inner "tip")')

        when:
        try (WordRunInsertion insertion = new WordRunInsertion(paragraph, paragraph.runs[0].CTR, WordParagraphs.Container.HYPERLINK)) {
            new MarkdownInlines(markdownValues.styles(), new MarkdownRuns.Inserting(insertion), new MarkdownNotes.Inside()).render(tree)
        }

        then:
        verifyAll {
            new XWPFParagraph(paragraph.CTP, document).runs*.text() == ['inner', 'anchor']
            paragraph.CTP.sizeOfHyperlinkArray() == 0
            relationshipTargets(document).isEmpty()
        }
    }

    def 'a link written in front of an anchor is a hyperlink in front of it with the relationship of the paragraph'() {
        given:
        XWPFParagraph paragraph = OpenedDocuments.paragraphOfRuns(document, ['<w:t>anchor</w:t>'])
        Node tree = paragraphOf('[inner](https://example.org/inner)')

        when:
        try (WordRunInsertion insertion = new WordRunInsertion(paragraph, paragraph.runs[0].CTR, WordParagraphs.Container.FLOW)) {
            new MarkdownInlines(markdownValues.styles(), new MarkdownRuns.Inserting(insertion), new MarkdownNotes.Inside()).render(tree)
        }

        then:
        verifyAll {
            paragraph.CTP.hyperlinkList.size() == 1
            paragraph.CTP.hyperlinkList[0].RList*.TList.flatten()*.stringValue == ['inner']
            relationshipTargets(document) == ['https://example.org/inner']
            paragraph.CTP.RList*.TList.flatten()*.stringValue == ['anchor']
        }
    }

    def 'the alt text of an image is its text its code and its html with a soft line break as a space and nothing else'() {
        given:
        XWPFParagraph paragraph = document.createParagraph()

        when:
        appendingTo(paragraph).render(paragraphOf('![a *b* `c` <i>d</i>\ne](https://example.org/x.png "t")'))

        then:
        paragraph.text == 'a b c <i>d</i> e'
    }
}
