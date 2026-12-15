package org.libprunus.document.text.output

import static org.libprunus.document.text.output.ReportText.*

import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import org.libprunus.document.rendering.RenderKind
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.document.text.output.fixture.LimitBoundary
import org.libprunus.document.text.output.fixture.TextLimitsFixtures
import org.libprunus.document.text.preparation.TextPreparationAllowance
import spock.lang.Specification

class TextTemplatesOutputLimitIntegrationSpec extends Specification {
    private static final String MULTIBYTE_VALUE = 'é€😀'
    private static final int MULTIBYTE_VALUE_BYTES = 9
    private static final String HIGH_SURROGATE = String.valueOf((char) 0xD83D)
    private static final String LOW_SURROGATE = String.valueOf((char) 0xDE00)

    private static int utf8Length(String text) {
        text.getBytes(StandardCharsets.UTF_8).length
    }

    def 'fill admits multibyte output at its exact byte limit and refuses one byte short without text'() {
        given:
        def values = TemplateValues.builder().text('name', MULTIBYTE_VALUE).build()
        def limits = TextLimitsFixtures.limits('Hi '.length() + MULTIBYTE_VALUE_BYTES + boundary.offset)

        when:
        def filled = TextTemplates.fill('Hi {{name}}', values, limits)

        then:
        filled == boundary.expected('Hi ' + MULTIBYTE_VALUE)

        where:
        boundary << LimitBoundary.values().toList()
    }

    def 'a surrogate pair split between a literal and a value is counted once as four bytes'() {
        given:
        def values = TemplateValues.builder().text('name', LOW_SURROGATE).build()
        def limits = TextLimitsFixtures.limits(4 + boundary.offset)

        when:
        def filled = TextTemplates.fill(HIGH_SURROGATE + '{{name}}', values, limits)

        then:
        filled == boundary.expected(HIGH_SURROGATE + LOW_SURROGATE)

        where:
        boundary << LimitBoundary.values().toList()
    }

    def 'a high surrogate left open at the end of the output is refused as invalid Unicode'() {
        given:
        def values = TemplateValues.builder().text('name', 'x').build()

        when:
        def filled = TextTemplates.fill('{{name}}' + HIGH_SURROGATE, values, TextLimitsFixtures.limits())

        then:
        filled == new TextFill.InvalidUnicode()
    }

    def 'the blank line generated between the body and a report section counts toward the output limit'() {
        given:
        def field = new TextTemplates.ReportField.Visible('Site', ValuePosition.ROOT, RenderKind.TEXT, 'é', Optional.empty())
        def member = LIMITS.newMemberBudget()
        def section = TextTemplates.prepareReportFields(4, [field], HIDDEN, LIMITS, { false }, ALLOWANCE, member)
                .prepared()
                .takeReportSection(PreparedText.ReportFormat.PLAIN_TEXT, ALLOWANCE)
                .section()
        def expected = 'Body\n\nSite: \n\né'
        def request = main('Body', TextOutputKind.PLAIN_TEXT)
                .reportSections([new TextRequest.ReportSection(4, section)])
                .limits(TextLimitsFixtures.limits(utf8Length(expected) + boundary.offset))
                .build()

        when:
        def preparation = TextTemplates.prepare(request, ALLOWANCE, member)
        def outcome = preparation instanceof TextPreparation.Ready ? preparation.prepared().fill() : preparation.failure()

        then:
        outcome == boundary.expected(expected)

        where:
        boundary << LimitBoundary.values().toList()
    }

    def 'cancellation after preparation returns no partial text'() {
        given:
        def stop = new AtomicBoolean()
        def prepared = TextTemplates.prepare(main('Body', TextOutputKind.PLAIN_TEXT).cancelled(stop::get).build()).prepared()
        stop.set(true)

        when:
        def filled = prepared.fill()

        then:
        filled == new TextFill.Cancelled()
    }

    def 'repeated plain literals are kept as the literal text itself without a wrapper per literal'() {
        given:
        def member = LIMITS.newMemberBudget()
        def ledger = new TextPreparationAllowance.Ledger(member, ALLOWANCE, LIMITS.markdownLimits(), { false })
        def values = new TextMarkdownValues(
                ledger, LIMITS, OptionalInt.empty(), HIDDEN, TextOutputKind.PLAIN_TEXT, null, '')

        when:
        5.times { values.literal('same') }

        then:
        verifyAll {
            values.plain == ['same'] * 5
            values.plain.every { it instanceof String }
        }
    }
}
