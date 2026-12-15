package org.libprunus.document.word.template

import ch.qos.logback.classic.Level
import org.libprunus.document.DocumentRefusal
import org.libprunus.document.markdown.fixture.MarkdownBudgetCase
import org.libprunus.document.markdown.fixture.RefusalLog
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.mapping.ValueConsumption
import org.libprunus.document.template.mapping.ValueUse
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.document.word.WordDocuments
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.RenderPath
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.WordLimits
import org.libprunus.document.word.markdown.WordConversion
import org.libprunus.document.word.template.fixture.FillRun
import org.libprunus.document.word.value.WordValueRefusal
import spock.lang.ResourceLock
import spock.lang.Specification

@ResourceLock('org.libprunus.document')
class WordMarkdownLimitsIntegrationSpec extends Specification {
    private static final String FIELD = 'privateNote'
    private static final String PART = 'privateItems'

    def '#path applies the selected #budget budget and emits only the refusal event when it is exceeded (#fits)'() {
        given:
        WordLimits limits = WordLimitsBuilder.limits(markdownLimits: budget.limits(fits))
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        RefusalLog log = new RefusalLog()
        WordValueRefusal reason = switch (budget) {
            case MarkdownBudgetCase.NESTING -> WordValueRefusal.NESTING_TOO_DEEP
            case MarkdownBudgetCase.NODES -> WordValueRefusal.NODE_LIMIT
            case MarkdownBudgetCase.SOURCE_CHARACTERS, MarkdownBudgetCase.TOTAL_CHARACTERS,
                    MarkdownBudgetCase.TABLE_CELLS -> WordValueRefusal.VALUE_TOO_LONG
        }
        Object expected = fits ? success(path) : refused(path, reason)
        List<List<Object>> expectedEvents = fits ? [] : [[MarkdownRefusal.name, Level.DEBUG, budget.parseMessage(), null]]
        List<List<List<String>>> expectedTables =
                fits && budget == MarkdownBudgetCase.TABLE_CELLS ? [[['a', 'b'], ['x', 'y']]] : []

        when:
        Object result = render(path, budget.markdown(), limits, out)

        then:
        WordReadback output = out.size() == 0 ? null : WordReadback.of(out.toByteArray())
        verifyAll {
            result == expected
            (output?.bodyTexts() ?: []) == (fits ? [MarkdownBudgetCase.MARKER] : [])
            (output?.tableTexts() ?: []) == expectedTables
            (out.size() > 0) == fits
            log.events() == expectedEvents
        }

        cleanup:
        log?.close()

        where:
        [path, budget, fits] << [RenderPath.values().toList(), MarkdownBudgetCase.values().toList(), [true, false]].combinations()
    }

    def '#path uses the explicit Markdown nesting limit instead of the derived Word nesting limit (#selected)'() {
        given:
        int wordNesting = 2
        int markdownNesting = wordNesting + 1
        String source = '> ' * markdownNesting + MarkdownBudgetCase.MARKER
        Map options = [maximumNesting: wordNesting]
        if (selected) {
            options.markdownLimits = MarkdownLimits.builder().maximumNesting(markdownNesting).build()
        }
        WordLimits limits = WordLimitsBuilder.limits(options)
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        RefusalLog log = new RefusalLog()

        when:
        Object result = render(path, source, limits, out)

        then:
        verifyAll {
            result == (selected ? success(path) : refused(path, WordValueRefusal.NESTING_TOO_DEEP))
            if (selected) {
                WordReadback.of(out.toByteArray()).bodyTexts() == [MarkdownBudgetCase.MARKER]
                log.events().isEmpty()
            } else {
                out.size() == 0
                log.events() == [[MarkdownRefusal.name, Level.DEBUG, MarkdownBudgetCase.NESTING.parseMessage(), null]]
            }
        }

        cleanup:
        log?.close()

        where:
        [path, selected] << [RenderPath.values().toList(), [true, false]].combinations()
    }

    def 'a selected cumulative source budget spans repeated Word values and reports the first refused item once (#fits)'() {
        given:
        byte[] template = WordTemplateBuilder.template()
                .paragraph('{{#' + PART + '}}')
                .paragraph('{{' + FIELD + '}}')
                .paragraph('{{/' + PART + '}}')
                .build()
        String source = MarkdownBudgetCase.LINK
        TemplateValues values = TemplateValues.builder().part(PART, [markdownValue(source), markdownValue(source)]).build()
        MarkdownLimits selected = MarkdownLimits.builder().maximumTotalCharacters(source.length() * 2L - (fits ? 0 : 1)).build()
        WordLimits limits = WordLimitsBuilder.limits(markdownLimits: selected)
        RefusalLog log = new RefusalLog()
        def group = ValuePosition.ROOT.member(PART)
        WordFill expected = fits ? new WordFill.Filled(new ValueConsumption([
            new ValueConsumption.Use(group, ValueUse.REPEAT_COUNT),
            new ValueConsumption.Use(group.index(0).member(FIELD), ValueUse.INSERTED),
            new ValueConsumption.Use(group.index(1).member(FIELD), ValueUse.INSERTED)
        ])) : WordFill.Unfilled.at(WordValueRefusal.VALUE_TOO_LONG, group.index(1).member(FIELD))
        List<List<Object>> expectedEvents = fits ? [] : [[MarkdownRefusal.name, Level.DEBUG, MarkdownBudgetCase.TOTAL_CHARACTERS.parseMessage(), null]]

        when:
        FillRun run = FillRun.of(template, values, limits)

        then:
        List<String> texts = run.bytes.length == 0 ? [] : run.readback().bodyTexts()
        verifyAll {
            run.result == expected
            texts == (fits ? [MarkdownBudgetCase.MARKER, MarkdownBudgetCase.MARKER] : [])
            (run.bytes.length > 0) == fits
            log.events() == expectedEvents
        }

        cleanup:
        log?.close()

        where:
        fits << [true, false]
    }

    def '#path with an explicit table allowance admits padding beyond the Word character clamp (#selected)'() {
        given:
        int columns = 12
        int bodyRows = 12
        long preflightCells = columns * (bodyRows + 2L)
        String source = ('a|' * (columns - 1)) + 'a\n' + ('-|' * (columns - 1)) + '-' + ('\nx|y' * bodyRows)
        Map<String, Object> settings = [maximumValueCharacters: source.length()]
        if (selected) {
            settings.markdownLimits = MarkdownLimits.builder().maximumTableCells(preflightCells).build()
        }
        WordLimits limits = WordLimitsBuilder.limits(settings)
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        RefusalLog log = new RefusalLog()
        Object expected = selected ? success(path) : refused(path, WordValueRefusal.VALUE_TOO_LONG)
        List<List<Object>> expectedEvents = selected ? [] : [[MarkdownRefusal.name, Level.DEBUG, MarkdownBudgetCase.TABLE_CELLS.parseMessage(), null]]

        when:
        Object result = render(path, source, limits, out)

        then:
        List tables = out.size() == 0 ? [] : WordReadback.of(out.toByteArray()).tableTexts()
        List<Integer> rowWidths = tables.isEmpty() ? [] : tables.first().collect { it.size() }
        verifyAll {
            result == expected
            tables.size() == (selected ? 1 : 0)
            rowWidths == (selected ? [columns] * (bodyRows + 1) : [])
            (out.size() > 0) == selected
            log.events() == expectedEvents
        }

        cleanup:
        log?.close()

        where:
        [path, selected] << [RenderPath.values().toList(), [true, false]].combinations()
    }

    def '#path keeps the independent Word character allowance for repeated references and logs its refusal once (#fits)'() {
        given:
        String definition = '[^1]: private-definition'
        String source = MarkdownBudgetCase.LINK + ' x[^1] y[^1]\n\n' + definition
        int limit = source.length() - (fits ? 0 : 1)
        WordLimits limits = WordLimitsBuilder.limits(maximumValueCharacters: limit, markdownLimits: MarkdownLimits.builder().build())
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        RefusalLog log = new RefusalLog()
        Object expected = fits ? success(path) : refused(path, WordValueRefusal.VALUE_TOO_LONG)
        List<List<Object>> expectedEvents = fits ? [] : [[DocumentRefusal.name, Level.DEBUG, 'Document refused: rule=VALUE_CHARACTERS stage=WORD_MARKDOWN_VALUE', null]]

        when:
        Object result = render(path, source, limits, out)

        then:
        List<String> notes = out.size() == 0 ? [] : WordReadback.of(out.toByteArray()).footnotes
        verifyAll {
            result == expected
            notes == (fits ? ['private-definition', 'private-definition'] : [])
            (out.size() > 0) == fits
            log.events() == expectedEvents
        }

        cleanup:
        log?.close()

        where:
        [path, fits] << [RenderPath.values().toList(), [true, false]].combinations()
    }

    def '#path charges a shared footnote table once against the selected table allowance and logs only its refusal (#fits)'() {
        given:
        String definition = '[^1]: private-definition\n\n    ' + MarkdownBudgetCase.TABLE.replace('\n', '\n    ')
        String source = MarkdownBudgetCase.LINK + ' x[^1] y[^1]\n\n' + definition
        long originalCells = 6
        long allowance = originalCells - (fits ? 0 : 1)
        WordLimits limits = WordLimitsBuilder.limits(markdownLimits: MarkdownLimits.builder().maximumTableCells(allowance).build())
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        RefusalLog log = new RefusalLog()
        Object expected = fits ? success(path) : refused(path, WordValueRefusal.VALUE_TOO_LONG)
        List<List<Object>> expectedEvents = fits ? [] : [[MarkdownRefusal.name, Level.DEBUG, MarkdownBudgetCase.TABLE_CELLS.parseMessage(), null]]

        when:
        Object result = render(path, source, limits, out)

        then:
        List<List<String>> outlines = out.size() == 0 ? [] : OutputPackage.referencedFootnoteOutlines(out.toByteArray())
        int notesWithTables = outlines.count { outline -> outline.any { it.startsWith('T:') } }
        verifyAll {
            result == expected
            notesWithTables == (fits ? 2 : 0)
            (out.size() > 0) == fits
            log.events() == expectedEvents
        }

        cleanup:
        log?.close()

        where:
        [path, fits] << [RenderPath.values().toList(), [true, false]].combinations()
    }

    def '#path without a selected budget keeps the Word character cap on the shared footnote table'() {
        given:
        int columns = 20
        int bodyRows = 16
        String table = ('a|' * (columns - 1)) + 'a\n' + ('-|' * (columns - 1)) + '-' + ('\nx|y' * bodyRows)
        String definition = '[^1]: private-definition\n\n    ' + table.replace('\n', '\n    ')
        String source = MarkdownBudgetCase.LINK + ' x[^1] y[^1]\n\n' + definition
        long tableCells = columns * (bodyRows + 2L)
        int characterLimit = (tableCells - 1) as int
        assert source.length() <= characterLimit
        WordLimits limits = WordLimitsBuilder.limits(maximumValueCharacters: characterLimit)
        ByteArrayOutputStream out = new ByteArrayOutputStream()
        RefusalLog log = new RefusalLog()

        when:
        Object result = render(path, source, limits, out)

        then:
        verifyAll {
            result == refused(path, WordValueRefusal.VALUE_TOO_LONG)
            out.size() == 0
            log.events() == [[MarkdownRefusal.name, Level.DEBUG, MarkdownBudgetCase.TABLE_CELLS.parseMessage(), null]]
        }

        cleanup:
        log?.close()

        where:
        path << RenderPath.values()
    }

    private static TemplateValues markdownValue(String source) {
        TemplateValues.builder().markdown(FIELD, source).build()
    }

    private static Object render(RenderPath path, String source, WordLimits limits, ByteArrayOutputStream out) {
        if (path == RenderPath.FROM_MARKDOWN) {
            return WordDocuments.fromMarkdown(source, limits, out)
        }
        byte[] template = WordTemplateBuilder.template().paragraph('{{' + FIELD + '}}').build()
        WordTemplates.fill(new ByteArrayInputStream(template), markdownValue(source), limits, out)
    }

    private static Object success(RenderPath path) {
        path == RenderPath.FROM_MARKDOWN ? new WordConversion.Converted() : new WordFill.Filled(new ValueConsumption([
            new ValueConsumption.Use(ValuePosition.ROOT.member(FIELD), ValueUse.INSERTED)
        ]))
    }

    private static Object refused(RenderPath path, WordValueRefusal reason) {
        path == RenderPath.FROM_MARKDOWN ? new WordConversion.Unconverted(reason) :
            WordFill.Unfilled.at(reason, ValuePosition.ROOT.member(FIELD))
    }
}
