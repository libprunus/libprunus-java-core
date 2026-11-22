package org.libprunus.document.word

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFTable
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.word.fixture.MarkdownShapes
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import spock.lang.Specification

class MarkdownPlaceholderPlacesIntegrationSpec extends Specification {

    private static byte[] fill(byte[] template, String markdown) {
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        WordTemplates.fill(new ByteArrayInputStream(template), TemplateValues.builder().markdown('body', markdown).build(),
                WordLimitsBuilder.limits(), out)
        out.toByteArray()
    }

    def 'a block value in the only paragraph of a header or footer replaces that paragraph'() {
        given:
        byte[] template = place == 'header' ? WordTemplateBuilder.template().paragraph('Body').header('{{body}}').build()
                : WordTemplateBuilder.template().paragraph('Body').footer('{{body}}').build()

        when:
        WordReadback result = WordReadback.of(fill(template, '# Title\n\nline'))

        then:
        verifyAll {
            result.bodyTexts() == ['Body']
            (place == 'header' ? result.headers : result.footers) == [['Title', 'line']]
            (place == 'header' ? result.footers : result.headers).every { it.every { text -> !text.contains('Title') } }
        }

        where:
        place << ['header', 'footer']
    }

    def 'a block value that ends in a table in a cell keeps one empty paragraph after the table'() {
        given:
        byte[] template = WordTemplateBuilder.template().table([['Group', '{{body}}']]).build()

        when:
        byte[] result = fill(template, 'intro\n\n| a |\n|---|\n| b |')

        then:
        XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(result))
        def cell = document.tables[0].getRow(0).getCell(1)
        verifyAll {
            cell.bodyElements*.class*.simpleName == ['XWPFParagraph', 'XWPFTable', 'XWPFParagraph']
            cell.paragraphs*.text == ['intro', '']
            cell.tables[0].rows*.tableCells*.text.flatten() == ['a', 'b']
        }

        cleanup:
        document?.close()
    }

    def 'a block value that ends in a table in a header or footer keeps one empty paragraph after the table'() {
        given:
        byte[] template = place == 'header' ? WordTemplateBuilder.template().paragraph('Body').header('{{body}}').build()
                : WordTemplateBuilder.template().paragraph('Body').footer('{{body}}').build()

        when:
        byte[] result = fill(template, 'intro\n\n| a |\n|---|\n| b |')

        then:
        XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(result))
        def part = place == 'header' ? document.headerList[0] : document.footerList[0]
        verifyAll {
            part.bodyElements*.class*.simpleName == ['XWPFParagraph', 'XWPFTable', 'XWPFParagraph']
            part.paragraphs*.text == ['intro', '']
        }

        cleanup:
        document?.close()

        where:
        place << ['header', 'footer']
    }

    def 'two tables in a row in the body keep their order and no paragraph is left between them'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph('Before').paragraph('{{body}}').build()

        when:
        byte[] result = fill(template, '| a |\n|---|\n| b |\n\n| c |\n|---|\n| d |')

        then:
        XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(result))
        verifyAll {
            document.bodyElements*.class*.simpleName == ['XWPFParagraph', 'XWPFTable', 'XWPFTable']
            document.tables*.rows*.tableCells*.text*.flatten() == [['a', 'b'], ['c', 'd']]
        }

        cleanup:
        document?.close()
    }

    def 'a table follows a table of the template that comes before the placeholder'() {
        given:
        byte[] template = WordTemplateBuilder.template().table([['Draft']]).paragraph('{{body}}').build()

        when:
        byte[] result = fill(template, '| a |\n|---|\n| b |')

        then:
        XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(result))
        verifyAll {
            document.bodyElements*.class*.simpleName == ['XWPFTable', 'XWPFTable']
            document.tables*.rows*.tableCells*.text*.flatten() == [['Draft'], ['a', 'b']]
        }

        cleanup:
        document?.close()
    }

    def 'a table follows a block content control that comes before the placeholder'() {
        given:
        byte[] template = WordTemplateBuilder.template().contentControl('Draft notes').paragraph('{{body}}').build()

        when:
        byte[] result = fill(template, '| a |\n|---|\n| b |')

        then:
        XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(result))
        verifyAll {
            document.bodyElements*.class*.simpleName == ['XWPFSDT', 'XWPFTable']
            document.tables[0].rows*.tableCells*.text.flatten() == ['a', 'b']
        }

        cleanup:
        document?.close()
    }

    def 'a table in a cell that has cell properties lands after the paragraph before it'() {
        given:
        XWPFDocument base = new XWPFDocument()
        def baseCell = base.createTable(1, 1).getRow(0).getCell(0)
        baseCell.setText('{{body}}')
        baseCell.CTTc.addNewTcPr().addNewTcW()
        ByteArrayOutputStream written = new ByteArrayOutputStream()
        base.withCloseable { it.write(written) }

        when:
        byte[] result = fill(written.toByteArray(), 'intro\n\n| a |\n|---|\n| b |')

        then:
        XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(result))
        def cell = document.tables[0].getRow(0).getCell(0)
        verifyAll {
            cell.CTTc.isSetTcPr()
            cell.bodyElements*.class*.simpleName == ['XWPFParagraph', 'XWPFTable', 'XWPFParagraph']
            cell.paragraphs*.text == ['intro', '']
        }

        cleanup:
        document?.close()
    }

    def 'a block value that ends in a paragraph in a cell has no empty paragraph after it'() {
        given:
        byte[] template = WordTemplateBuilder.template().table([['Group', '{{body}}']]).build()

        when:
        WordReadback result = WordReadback.of(fill(template, '| a |\n|---|\n| b |\n\nafter'))

        then:
        result.tableTexts()[0][0] == ['Group', 'after']
    }

    def 'lists nested past the nine levels Word numbers are clamped to the ninth'() {
        given:
        ByteArrayOutputStream out = new ByteArrayOutputStream()

        when:
        WordDocuments.fromMarkdown(MarkdownShapes.bulletLists(11), WordLimitsBuilder.limits(maximumNesting: 12), out)

        then:
        WordReadback result = WordReadback.of(out.toByteArray())
        verifyAll {
            result.bodyTexts() == MarkdownShapes.texts(11)
            result.body*.numbering*.level == [0, 1, 2, 3, 4, 5, 6, 7, 8, 8, 8]
        }
    }

    def 'a bold placeholder run gives its formatting to every run of an inline value and a plain one adds none'() {
        given:
        byte[] template = WordTemplateBuilder.template().paragraph([text: '{{body}}', bold: bold]).build()

        when:
        WordReadback result = WordReadback.of(fill(template, '*x* y'))

        then:
        verifyAll {
            result.bodyTexts() == ['x y']
            result.propertyValuesOver(0, 'x', 'formatting') == [italicFormatting]
            result.propertyValuesOver(0, ' y', 'formatting') == [plainFormatting]
        }

        where:
        bold  || italicFormatting | plainFormatting
        true  || 'bold+italic'    | 'bold'
        false || 'italic'         | 'plain'
    }
}
