package org.libprunus.document.word.template

import static org.libprunus.document.text.output.ReportText.EMPTY
import static org.libprunus.document.text.output.ReportText.freezeForWord

import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import org.libprunus.document.template.TemplateContract.TemplateSyntax
import org.libprunus.document.text.report.ReportMarkdownRefusal
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import spock.lang.Specification

class WordReportSectionsIntegrationSpec extends Specification {
    private enum Order {
        DUPLICATE,
        REVERSED
    }

    def 'independently prepared sections appear once each in input order after the template body'() {
        given:
        def source = template()
        def sections = [section(3, '**Wind** stable'), section(8, '[Map](/map)')]
        def request = WordRequest.builder().template(source).tree(EMPTY).limits(WordLimitsBuilder.limits())
            .reportSections(sections).build()
        sections.clear()
        def output = new ByteArrayOutputStream()

        when:
        def result = WordTemplates.fill(request, output)

        then:
        result instanceof WordFill.Filled
        def docx = WordReadback.of(output.toByteArray())
        verifyAll {
            docx.bodyTexts() == ['Kite inventory', 'Wind stable', 'Map']
            docx.body[1].propertyValuesOver('Wind', 'formatting') == ['bold']
            docx.body[2].hyperlinks == ['Map -> /map']
            docx.getHeaders() == [['Inventory']]
        }
    }

    def 'duplicate or reversed report ordinals are refused while the template input is still unread'() {
        given:
        def source = template()
        int originalBytes = source.content().available()
        int next = switch (order) {
            case Order.DUPLICATE -> 4
            case Order.REVERSED -> 3
        }
        def builder = WordRequest.builder().template(source).tree(EMPTY).limits(WordLimitsBuilder.limits())
            .reportSections([section(4, 'Wind'), section(next, 'Map')])

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Invalid report section order'
            source.content().available() == originalBytes
        }

        where:
        order << Order.values()
    }

    def 'a Word reparse refusal preserves the second section ordinal and writes zero bytes'() {
        given:
        def limits = WordLimitsBuilder.limits(markdownLimits: MarkdownLimits.builder().maximumNodes(3).build())
        def sections = [section(3, 'Wind'), section(12, '**Map**')]
        def request = WordRequest.builder().template(template()).tree(EMPTY).limits(limits)
            .reportSections(sections).build()
        def output = new ByteArrayOutputStream()

        when:
        def result = WordTemplates.fill(request, output)

        then:
        verifyAll {
            result == WordFill.Unfilled.inReport(
                new ReportMarkdownRefusal(MarkdownRefusal.NODE_LIMIT, 12, Optional.empty()))
            output.size() == 0
        }
    }

    private static WordTemplate template() {
        byte[] bytes = WordTemplateBuilder.template().paragraph('Kite inventory').header('Inventory').build()
        new WordTemplate(new ByteArrayInputStream(bytes), TemplateSyntax.SCALAR_LIST)
    }

    private static WordRequest.ReportSection section(int ordinal, String text) {
        new WordRequest.ReportSection(ordinal, freezeForWord(text, ordinal))
    }
}
