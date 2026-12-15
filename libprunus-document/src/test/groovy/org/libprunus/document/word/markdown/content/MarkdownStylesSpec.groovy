package org.libprunus.document.word.markdown.content

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFRun
import org.apache.poi.xwpf.usermodel.XWPFStyle
import org.libprunus.document.word.fixture.WordTemplateBuilder
import spock.lang.Specification

class MarkdownStylesSpec extends Specification {

    private final List<XWPFDocument> opened = []

    def cleanup() {
        opened*.close()
    }

    private XWPFDocument open(byte[] bytes) {
        XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(bytes))
        opened << document
        document
    }

    private XWPFDocument blank() {
        XWPFDocument document = new XWPFDocument()
        opened << document
        document
    }

    private static long countNamed(XWPFDocument document, String name) {
        document.styles.styles.count { XWPFStyle style -> style.name == name }
    }

    def 'a named style is its id when the template has it'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().withBuiltInStyles().build())
        MarkdownStyles styles = new MarkdownStyles(document)

        expect:
        styles.id(style) == expectedId

        where:
        style                            || expectedId
        MarkdownStyle.QUOTE              || 'Quote'
        MarkdownStyle.CODE_CHARACTER     || 'HTMLCode'
        MarkdownStyle.CODE_PARAGRAPH     || 'HTMLPreformatted'
        MarkdownStyle.LIST_PARAGRAPH     || 'ListParagraph'
        MarkdownStyle.TABLE              || 'TableGrid'
    }

    def 'the styles of footnotes and hyperlinks are found by their names whatever their ids are'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template()
                .characterStyle('Link1', 'Hyperlink')
                .characterStyle('Mark1', 'footnote reference')
                .paragraphStyle('Text1', 'footnote text')
                .build())
        MarkdownStyles styles = new MarkdownStyles(document)

        expect:
        verifyAll {
            styles.id(MarkdownStyle.HYPERLINK) == 'Link1'
            styles.id(MarkdownStyle.FOOTNOTE_REFERENCE) == 'Mark1'
            styles.id(MarkdownStyle.FOOTNOTE_TEXT) == 'Text1'
        }
    }

    def 'a generated table header supplies bold through its paragraph style'() {
        given:
        XWPFDocument document = blank()

        when:
        String id = new MarkdownStyles(document).id(MarkdownStyle.TABLE_HEADER)

        then:
        document.styles.getStyle(id).getCTStyle().getRPr().sizeOfBArray() == 1
    }

    def 'a missing named style is installed once with its required category and display name'() {
        given:
        XWPFDocument document = blank()
        MarkdownStyles styles = new MarkdownStyles(document)

        when:
        String id = styles.id(style)

        then:
        verifyAll {
            document.styles.getStyle(id).name == style.styleName()
            document.styles.getStyle(id).type == style.type
            countNamed(document, style.styleName()) == 1
        }

        where:
        style << MarkdownStyle.values().toList()
    }

    def 'a heading style is found by its name whatever its id is'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraphStyle('1', 'heading 1').paragraphStyle('2', 'heading 2').build())
        MarkdownStyles styles = new MarkdownStyles(document)

        expect:
        verifyAll {
            styles.heading(1) == '1'
            styles.heading(2) == '2'
            countNamed(document, 'heading 1') == 1
            countNamed(document, 'heading 2') == 1
        }
    }

    def 'a missing heading style is defined once, as a bold paragraph style of its size that carries its outline level'() {
        given:
        XWPFDocument document = blank()
        MarkdownStyles styles = new MarkdownStyles(document)

        when:
        String first = styles.heading(level)
        String again = styles.heading(level)

        then:
        XWPFStyle style = document.styles.getStyle(first)
        verifyAll {
            first == again
            countNamed(document, "heading ${level}".toString()) == 1
            document.styles.numberOfStyles == 1
            style.name == "heading ${level}"
            style.CTStyle.type.toString() == 'paragraph'
            style.CTStyle.PPr.outlineLvl.val == level - 1
            style.CTStyle.RPr.sizeOfBArray() == 1
            style.CTStyle.RPr.szArray[0].val == halfPoints
        }

        where:
        level | halfPoints
        1     | 32
        2     | 26
        3     | 24
        4     | 22
        5     | 20
        6     | 20
    }

    def 'a heading style id already used by a style of another name is not taken over'() {
        given:
        XWPFDocument document = open(WordTemplateBuilder.template().paragraphStyle('Heading1', 'Ueberschrift 1').build())
        MarkdownStyles styles = new MarkdownStyles(document)

        when:
        String id = styles.heading(1)

        then:
        verifyAll {
            id != 'Heading1'
            document.styles.getStyle(id).name == 'heading 1'
            document.styles.getStyle('Heading1').name == 'Ueberschrift 1'
            document.styles.numberOfStyles == 2
        }
    }

    def 'a footnote mark takes the reference style of the template or the installed superscript character style'() {
        given:
        XWPFDocument document = styled ? open(WordTemplateBuilder.template().characterStyle('FootnoteReference', 'footnote reference').build()) : blank()
        XWPFRun run = document.createParagraph().createRun()

        when:
        XWPFRun marked = new MarkdownStyles(document).markAsReference(run)

        then:
        verifyAll {
            marked.is(run)
            run.style == expectedStyle
            run.verticalAlignment?.toString() == expectedAlignment
        }

        where:
        styled || expectedStyle         | expectedAlignment
        true   || 'FootnoteReference'   | 'baseline'
        false  || 'FootnoteReference'   | 'baseline'
    }

    def 'a hyperlink run takes the hyperlink style of the template or its installed default'() {
        given:
        XWPFDocument document = styled ? open(WordTemplateBuilder.template().characterStyle('Hyperlink', 'Hyperlink').build()) : blank()
        XWPFRun run = document.createParagraph().createRun()

        when:
        new MarkdownStyles(document).markAsLink(run)

        then:
        verifyAll {
            run.style == expectedStyle
            document.styles.getStyle(expectedStyle).name == 'Hyperlink'
        }

        where:
        styled || expectedStyle
        true   || 'Hyperlink'
        false  || 'Hyperlink'
    }
}
