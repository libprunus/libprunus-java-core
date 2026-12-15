package org.libprunus.document.word.markdown.content

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.commonmark.node.Node
import org.commonmark.node.Visitor
import org.libprunus.document.word.markdown.fixture.WordMarkdownValues
import spock.lang.Specification

class MarkdownBlocksSpec extends Specification {

    private XWPFDocument document = new XWPFDocument()

    def cleanup() {
        document.close()
    }

    def 'a block of a kind the renderer does not know is refused naming its class and writes nothing'() {
        given:
        MarkdownValues markdownValues = WordMarkdownValues.of(document)
        MarkdownBlocks blocks = new MarkdownBlocks(markdownValues, new MarkdownSink.AppendingToDocument(document), new MarkdownNotes.Inside())
        Node unknown = new Node() {
            @Override
            void accept(Visitor visitor) {}
        }

        when:
        blocks.block(unknown)

        then:
        IllegalStateException refusal = thrown()
        verifyAll {
            refusal.message == 'Unsupported Markdown block: ' + unknown.getClass().name
            document.bodyElements.isEmpty()
        }
    }
}
