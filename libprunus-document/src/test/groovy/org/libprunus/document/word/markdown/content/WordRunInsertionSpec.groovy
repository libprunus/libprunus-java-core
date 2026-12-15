package org.libprunus.document.word.markdown.content

import static org.libprunus.document.word.fixture.OpenedDocuments.paragraphOfRuns

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFRun
import org.libprunus.document.word.structure.content.WordParagraphs
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTHyperlink
import spock.lang.Specification

class WordRunInsertionSpec extends Specification {

    private final XWPFDocument document = new XWPFDocument()

    def cleanup() {
        document.close()
    }

    def 'a hyperlink is written in front of the anchor where the anchor sits in the flow of the paragraph'() {
        given:
        XWPFParagraph paragraph = paragraphOfRuns(document, ['<w:t>anchor</w:t>'])

        when:
        CTHyperlink link
        try (WordRunInsertion insertion = new WordRunInsertion(paragraph, paragraph.runs[0].CTR, WordParagraphs.Container.FLOW)) {
            link = insertion.newHyperlink()
            link.addNewR().addNewT().setStringValue('linked')
        }

        then:
        verifyAll {
            link != null
            paragraph.CTP.hyperlinkList.size() == 1
            paragraph.CTP.hyperlinkList[0].is(link)
            new XWPFParagraph(paragraph.CTP, document).runs*.text() == ['linked', 'anchor']
        }
    }

    def 'a detached template hyperlink range takes the inserted link before its anchor'() {
        given:
        XWPFParagraph paragraph = paragraphOfRuns(document, ['<w:t>anchor</w:t>'])

        when:
        CTHyperlink link
        try (WordRunInsertion insertion = new WordRunInsertion(paragraph, paragraph.runs[0].CTR, WordParagraphs.Container.HYPERLINK)) {
            link = insertion.newHyperlink()
        }

        then:
        verifyAll {
            paragraph.CTP.hyperlinkList == [link]
            paragraph.CTP.RList*.TList.flatten()*.stringValue == ['anchor']
        }
    }

    def 'runs are written in front of the anchor in the order asked and the anchor stays where it was'() {
        given:
        XWPFParagraph paragraph = paragraphOfRuns(document, ['<w:t>before</w:t>', '<w:t>anchor</w:t>', '<w:t>after</w:t>'])
        def anchor = paragraph.runs[1].CTR

        when:
        try (WordRunInsertion insertion = new WordRunInsertion(paragraph, anchor, WordParagraphs.Container.FLOW)) {
            insertion.newRun().setText('one')
            insertion.newRun().setText('two')
        }

        then:
        new XWPFParagraph(paragraph.CTP, document).runs*.text() == ['before', 'one', 'two', 'anchor', 'after']
    }

    def 'the runs it hands out belong to the paragraph'() {
        given:
        XWPFParagraph paragraph = paragraphOfRuns(document, ['<w:t>anchor</w:t>'])
        XWPFRun first

        when:
        try (WordRunInsertion insertion = new WordRunInsertion(paragraph, paragraph.runs[0].CTR, WordParagraphs.Container.FLOW)) {
            first = insertion.newRun()
        }

        then:
        first.parent.is(paragraph)
    }
}
