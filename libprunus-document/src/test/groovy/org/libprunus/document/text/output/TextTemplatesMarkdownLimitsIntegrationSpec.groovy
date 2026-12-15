package org.libprunus.document.text.output

import ch.qos.logback.classic.Level
import org.libprunus.document.DocumentRefusal
import org.libprunus.document.markdown.fixture.MarkdownBudgetCase
import org.libprunus.document.markdown.fixture.RefusalLog
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import org.libprunus.document.template.TemplateValueMismatch
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.syntax.TemplateValueMatching
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.document.text.output.fixture.TextLimitsFixtures
import spock.lang.ResourceLock
import spock.lang.Specification

@ResourceLock('org.libprunus.document')
class TextTemplatesMarkdownLimitsIntegrationSpec extends Specification {
    private static final String FIELD = 'privateNote'
    private static final String PART = 'privateItems'
    private static final String TEMPLATE = 'Before {{' + FIELD + '}} after'
    private static final String REPEATED = '{{#' + PART + '}}[{{' + FIELD + '}}]{{/' + PART + '}}'
    private static final String EXPORTED_LINK = MarkdownBudgetCase.MARKER + ' (https://example.invalid/private-link)'

    def 'the #policy Markdown source budget controls parsing before plain output is produced'() {
        given:
        String source = MarkdownBudgetCase.LINK
        def limits = TextLimits.builder()
        if (sourceLimit != null) limits.markdownLimits(MarkdownLimits.builder().maximumSourceCharacters(sourceLimit).build())
        def log = new RefusalLog()

        when:
        def result = TextTemplates.fill(TEMPLATE, markdownValue(source), limits.build())

        then:
        verifyAll {
            result == (fits ? new TextFill.Filled(filledText(EXPORTED_LINK)) : sourceFailure(ValuePosition.ROOT.member(FIELD)))
            log.events() == (fits ? [] : [[MarkdownRefusal.name, Level.DEBUG, MarkdownBudgetCase.SOURCE_CHARACTERS.parseMessage(), null]])
        }

        cleanup:
        log?.close()

        where:
        policy     | sourceLimit                           || fits
        'default'  | null                                  || true
        'exact'    | MarkdownBudgetCase.LINK.length()       || true
        'one less' | MarkdownBudgetCase.LINK.length() - 1   || false
    }

    def 'a Markdown value refusal takes precedence over a filled text that is too large'() {
        given:
        TextLimits limits = TextLimits.builder().maximumOutputBytes(1)
                .markdownLimits(MarkdownLimits.builder().maximumSourceCharacters(1).build())
                .build()
        RefusalLog log = new RefusalLog()

        when:
        TextFill result = TextTemplates.fill(TEMPLATE, markdownValue(MarkdownBudgetCase.LINK), limits)

        then:
        verifyAll {
            result == sourceFailure(ValuePosition.ROOT.member(FIELD))
            log.events() == [[MarkdownRefusal.name, Level.DEBUG, MarkdownBudgetCase.SOURCE_CHARACTERS.parseMessage(), null]]
        }

        cleanup:
        log?.close()
    }

    def 'a selected #budget limit admits the exact visible text or returns a typed refusal and one redacted event (#fits)'() {
        given:
        String source = budget.markdown()
        TextLimits limits = TextLimits.builder().maximumOutputBytes(TextLimitsFixtures.DEFAULT_OUTPUT_BYTES)
                .markdownLimits(budget.limits(fits)).build()
        RefusalLog log = new RefusalLog()
        String visible = budget == MarkdownBudgetCase.TABLE_CELLS ? EXPORTED_LINK + '\n\na\tb\nx\ty' : EXPORTED_LINK
        TextFill expected = fits ? new TextFill.Filled(filledText(visible)) :
                budget.refusal == MarkdownRefusal.SOURCE_LIMIT ? sourceFailure(ValuePosition.ROOT.member(FIELD)) :
                new TextFill.Limited(budget.refusal == MarkdownRefusal.NODE_LIMIT ? TextLimit.NODE_LIMIT : TextLimit.MARKDOWN_STRUCTURE)
        List<List<Object>> expectedEvents = fits ? [] : [[MarkdownRefusal.name, Level.DEBUG, budget.parseMessage(), null]]

        when:
        TextFill result = TextTemplates.fill(TEMPLATE, markdownValue(source), limits)

        then:
        verifyAll {
            result == expected
            (result instanceof TextFill.Filled) == fits
            log.events() == expectedEvents
        }

        cleanup:
        log?.close()

        where:
        [budget, fits] << [MarkdownBudgetCase.values().toList(), [true, false]].combinations()
    }

    def 'a selected cumulative budget covers every repeated Markdown value and logs the first refusal once (#fits)'() {
        given:
        String source = MarkdownBudgetCase.LINK
        TemplateValues values = TemplateValues.builder().part(PART, [markdownValue(source), markdownValue(source)]).build()
        MarkdownLimits selected = MarkdownLimits.builder().maximumTotalCharacters(source.length() * 2L - (fits ? 0 : 1)).build()
        TextLimits limits = TextLimits.builder().maximumOutputBytes(TextLimitsFixtures.DEFAULT_OUTPUT_BYTES)
                .markdownLimits(selected).build()
        RefusalLog log = new RefusalLog()
        TextFill expected = fits ? new TextFill.Filled(('[' + EXPORTED_LINK + ']') * 2) :
                sourceFailure(ValuePosition.ROOT.member(PART).index(1).member(FIELD))
        List<List<Object>> expectedEvents = fits ? [] : [[MarkdownRefusal.name, Level.DEBUG, MarkdownBudgetCase.TOTAL_CHARACTERS.parseMessage(), null]]

        when:
        TextFill result = TextTemplates.fill(REPEATED, values, limits)

        then:
        verifyAll {
            result == expected
            (result instanceof TextFill.Filled) == fits
            log.events() == expectedEvents
        }

        cleanup:
        log?.close()

        where:
        fits << [true, false]
    }

    def 'a selected Markdown budget leaves a plain text value untouched and emits no refusal event'() {
        given:
        String source = MarkdownBudgetCase.LINK
        TemplateValues values = TemplateValues.builder().text(FIELD, source).build()
        MarkdownLimits selected = MarkdownLimits.builder().maximumSourceCharacters(1).build()
        TextLimits limits = TextLimits.builder().maximumOutputBytes(TextLimitsFixtures.DEFAULT_OUTPUT_BYTES)
                .markdownLimits(selected).build()
        RefusalLog log = new RefusalLog()

        when:
        TextFill result = TextTemplates.fill(TEMPLATE, values, limits)

        then:
        verifyAll {
            result == new TextFill.Filled(filledText(source))
            log.events().empty
        }

        cleanup:
        log?.close()
    }

    def 'the independent UTF-8 output cap still applies with a selected Markdown budget and logs only its refusal (#fits)'() {
        given:
        String source = MarkdownBudgetCase.LINK + ' café'
        String text = filledText(EXPORTED_LINK + ' café')
        int size = text.getBytes('UTF-8').length
        TextLimits limits = TextLimits.builder().maximumOutputBytes(size - (fits ? 0 : 1))
                .markdownLimits(MarkdownLimits.builder().build()).build()
        RefusalLog log = new RefusalLog()
        TextFill expected = fits ? new TextFill.Filled(text) : new TextFill.TooLarge()
        List<List<Object>> expectedEvents = fits ? [] : [[DocumentRefusal.name, Level.DEBUG, 'Document refused: rule=OUTPUT_BYTES stage=TEXT_OUTPUT', null]]

        when:
        TextFill result = TextTemplates.fill(TEMPLATE, markdownValue(source), limits)

        then:
        verifyAll {
            result == expected
            (result instanceof TextFill.Filled) == fits
            log.events() == expectedEvents
        }

        cleanup:
        log?.close()

        where:
        fits << [true, false]
    }

    private static TextFill sourceFailure(ValuePosition at) {
        TextFill.Unfilled.of(TemplateValueMatching.Mismatch.at(TemplateValueMismatch.VALUE_TOO_LONG, at))
    }

    private static TemplateValues markdownValue(String source) {
        TemplateValues.builder().markdown(FIELD, source).build()
    }

    private static String filledText(String source) {
        'Before ' + source + ' after'
    }
}
