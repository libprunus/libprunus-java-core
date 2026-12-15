package org.libprunus.document.word.template

import static org.libprunus.document.word.markdown.fixture.TableShape.HEADER_AND_DELIMITER_LINES

import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.document.word.fixture.ConversionRun
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.RenderPath
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import org.libprunus.document.word.inspection.WordLimits
import org.libprunus.document.word.markdown.WordConversion
import org.libprunus.document.word.template.fixture.FillRun
import org.libprunus.document.word.template.fixture.PartValues
import org.libprunus.document.word.value.WordValueRefusal
import spock.lang.Specification

class WordTemplatesLimitsIntegrationSpec extends Specification {
    private static final MarkdownLimits MARKDOWN_LIMITS = MarkdownLimits.builder().build()
    private static final int REFERENCES = 20
    private static final int DEFINITION_LENGTH = 50
    private static final int NARROW_COLUMNS = 2
    private static final int WIDE_COLUMNS = 6
    private static final int WIDE_BODY_ROWS = 20
    private static final int NARROW_BODY_ROWS = 1
    private static final int NARROW_TABLE_LINES = NARROW_BODY_ROWS + HEADER_AND_DELIMITER_LINES
    private static final int ENDER_LINES = 1
    private static final int NARROW_REAL_CELLS = NARROW_COLUMNS * (NARROW_BODY_ROWS + 1)
    private static final int WIDE_REAL_CELLS = WIDE_COLUMNS * (WIDE_BODY_ROWS + 1)
    private static final int FOOTNOTE_TABLE_COLUMNS = 40
    private static final int FOOTNOTE_TABLE_BODY_ROWS = 20
    private static final int FOOTNOTE_TABLE_BOUND =
            boundOf(FOOTNOTE_TABLE_COLUMNS, FOOTNOTE_TABLE_BODY_ROWS)
    private static final int FOOTNOTE_TABLE_CELLS =
            FOOTNOTE_TABLE_COLUMNS * (FOOTNOTE_TABLE_BODY_ROWS + 1)
    private static final int REFERENCES_THAT_FIT = 2
    private static final int RUN_BOUND =
            WIDE_COLUMNS *
                    (NARROW_TABLE_LINES + ENDER_LINES + HEADER_AND_DELIMITER_LINES + WIDE_BODY_ROWS)

    private static byte[] itemsTemplate() {
        WordTemplateBuilder.template()
                .paragraph('{{#group}}')
                .paragraph('{{name}}')
                .paragraph('{{/group}}')
                .paragraph('{{#batch}}')
                .paragraph('{{tag}}')
                .paragraph('{{/batch}}')
                .build()
    }

    private static TemplateValues itemValues(int groupCount, int batchCount) {
        TemplateValues.builder()
                .part('group', groupCount == 0 ? [] : (1..groupCount).collect { PartValues.named("f${it}".toString()) })
                .part('batch', batchCount == 0 ? [] : (1..batchCount).collect { TemplateValues.builder().text('tag', "c${it}".toString()).build() })
                .build()
    }

    private static String definitionSource() {
        '[^1]: ' + 'd' * DEFINITION_LENGTH
    }

    private static String sourceWithReferences(int references) {
        (['x[^1]'] * references).join(' ') + '\n\n' + definitionSource()
    }

    private static String tableDefinitionSource() {
        '[^1]: lead\n\n' + wideTable(FOOTNOTE_TABLE_COLUMNS, FOOTNOTE_TABLE_BODY_ROWS)
                .readLines()
                .collect { '    ' + it }
                .join('\n')
    }

    private static String tableFootnoteSource(int references) {
        (['x[^1]'] * references).join(' ') + '\n\n' + tableDefinitionSource()
    }

    private static String wideTable(int columns, int bodyRows) {
        ['|' + 'a|' * columns, '|' + '-|' * columns, *(['x|'] * bodyRows)].join('\n')
    }

    private static List<List<Integer>> footnoteTableCells(byte[] docx) {
        OutputPackage.referencedFootnoteOutlines(docx).collect { List<String> outline ->
            outline.findAll { String block -> block.startsWith('T:') }
                    .collect { String table -> table.substring(2).split('\\|', -1).length }
        }
    }

    private static int cellsOf(int columns, int bodyRows) {
        columns * (bodyRows + 1)
    }

    private static int boundOf(int columns, int bodyRows) {
        columns * (bodyRows + HEADER_AND_DELIMITER_LINES)
    }

    private static String narrowThenWide(String ender) {
        [wideTable(NARROW_COLUMNS, NARROW_BODY_ROWS), ender, wideTable(WIDE_COLUMNS, WIDE_BODY_ROWS)].join('\n')
    }

    private static String referencedText() {
        (['x'] * REFERENCES).join(' ')
    }

    def 'part items up to the item limit are rendered'() {
        when:
        FillRun run = FillRun.of(itemsTemplate(), itemValues(groupCount, batchCount), WordLimitsBuilder.limits(maximumItems: 5))

        then:
        verifyAll {
            run.result instanceof WordFill.Filled
            WordReadback.of(run.bytes).bodyTexts() ==
                    (groupCount == 0 ? [] : (1..groupCount).collect { "f${it}".toString() }) +
                    (batchCount == 0 ? [] : (1..batchCount).collect { "c${it}".toString() })
        }

        where:
        groupCount | batchCount
        5          | 0
        0          | 5
        3          | 2
    }

    def 'one part with more items than the limit is returned as too many items naming the part and nothing is written'() {
        when:
        FillRun run = FillRun.of(itemsTemplate(), itemValues(groupCount, batchCount), WordLimitsBuilder.limits(maximumItems: 5))

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.TOO_MANY_ITEMS, ValuePosition.ROOT.member(value))
            run.bytes.length == 0
        }

        where:
        groupCount | batchCount || value
        6          | 0          || 'group'
        0          | 6          || 'batch'
    }

    def 'the items of every part count together against the item limit'() {
        when:
        FillRun run = FillRun.of(itemsTemplate(), itemValues(3, 3), WordLimitsBuilder.limits(maximumItems: 5))

        then:
        verifyAll {
            run.result instanceof WordFill.Unfilled
            run.result.reason() == WordValueRefusal.TOO_MANY_ITEMS
            run.bytes.length == 0
        }
    }

    private static byte[] repeatedPartTemplate() {
        WordTemplateBuilder.template()
                .paragraph('{{#lines}}')
                .paragraph('{{name}}')
                .paragraph('{{/lines}}')
                .paragraph('between')
                .paragraph('{{#lines}}')
                .paragraph('{{name}}')
                .paragraph('{{/lines}}')
                .build()
    }

    private static TemplateValues lines(int count) {
        TemplateValues.builder().part('lines', (1..count).collect { PartValues.named("l${it}".toString()) }).build()
    }

    def 'a part repeated in the template is within the item limit when its items times its occurrences are'() {
        when:
        FillRun run = FillRun.of(repeatedPartTemplate(), lines(2), WordLimitsBuilder.limits(maximumItems: 4))

        then:
        verifyAll {
            run.result instanceof WordFill.Filled
            run.readback().bodyTexts() == ['l1', 'l2', 'between', 'l1', 'l2']
        }
    }

    def 'a part repeated in the template counts its items once per occurrence and one item more is too many'() {
        when:
        FillRun run = FillRun.of(repeatedPartTemplate(), lines(3), WordLimitsBuilder.limits(maximumItems: 4))

        then:
        verifyAll {
            run.result == WordFill.Unfilled.at(WordValueRefusal.TOO_MANY_ITEMS, ValuePosition.ROOT.member('lines'))
            run.bytes.length == 0
        }
    }

    def 'footnote references at the character limit are rendered as Word footnotes holding their definition and no label is left'() {
        given:
        String source = sourceWithReferences(REFERENCES)
        int limit = source.length()

        when:
        WordReadback result = path.render(source, WordLimitsBuilder.limits(maximumValueCharacters: limit))

        then:
        verifyAll {
            result.bodyTexts() == [referencedText()]
            result.body[0].footnoteReferences == REFERENCES
            result.footnotes == ['d' * DEFINITION_LENGTH] * REFERENCES
            !OutputPackage.allText(result.bytes).contains('[^')
        }

        where:
        path << RenderPath.values().toList()
    }

    def 'the source with repeated references fits the character limit exactly at the bound and both renderings keep every footnote'() {
        given:
        String source = sourceWithReferences(references)
        int bound = source.length()
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        WordLimits limits = WordLimitsBuilder.limits(maximumValueCharacters: bound)

        when:
        FillRun fill = FillRun.of(template, TemplateValues.builder().markdown('note', source).build(), limits)
        ConversionRun conversion = ConversionRun.of(source, limits)

        then:
        verifyAll {
            fill.result instanceof WordFill.Filled
            conversion.result == new WordConversion.Converted()
            fill.readback().footnotes.size() == references
            conversion.readback().footnotes.size() == references
        }

        where:
        references << [2, 5]
    }

    def 'the source with repeated references is returned as too long one character below the bound with nothing written'() {
        given:
        String source = sourceWithReferences(references)
        int bound = source.length()
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        WordLimits limits = WordLimitsBuilder.limits(maximumValueCharacters: bound - 1)

        when:
        FillRun fill = FillRun.of(template, TemplateValues.builder().markdown('note', source).build(), limits)
        ConversionRun conversion = ConversionRun.of(source, limits)

        then:
        verifyAll {
            fill.result == WordFill.Unfilled.at(WordValueRefusal.VALUE_TOO_LONG, ValuePosition.ROOT.member('note'))
            conversion.result == new WordConversion.Unconverted(WordValueRefusal.VALUE_TOO_LONG)
            fill.bytes.length == 0
            conversion.bytes.length == 0
        }

        where:
        references << [2, 5]
    }

    def 'repeated references retain the footnote table at its original padded bound'() {
        given:
        String source = tableFootnoteSource(references)
        int limit = FOOTNOTE_TABLE_BOUND
        assert source.length() <= limit
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        WordLimits limits = WordLimitsBuilder.limits(maximumValueCharacters: limit)

        when:
        FillRun fill = FillRun.of(template, TemplateValues.builder().markdown('note', source).build(), limits)
        ConversionRun conversion = ConversionRun.of(source, limits)

        then:
        verifyAll {
            fill.result instanceof WordFill.Filled
            conversion.result == new WordConversion.Converted()
            fill.readback().footnotes.size() == references
            conversion.readback().footnotes.size() == references
            footnoteTableCells(fill.bytes) == [[FOOTNOTE_TABLE_CELLS]] * references
            footnoteTableCells(conversion.bytes) == [[FOOTNOTE_TABLE_CELLS]] * references
        }

        where:
        references << [2, 3]
    }

    def 'a shared footnote table is refused one cell below its original padded bound with nothing written'() {
        given:
        String source = tableFootnoteSource(references)
        int limit = FOOTNOTE_TABLE_BOUND - 1
        assert source.length() <= limit
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        WordLimits limits = WordLimitsBuilder.limits(maximumValueCharacters: limit)

        when:
        FillRun fill = FillRun.of(template, TemplateValues.builder().markdown('note', source).build(), limits)
        ConversionRun conversion = ConversionRun.of(source, limits)

        then:
        verifyAll {
            fill.result == WordFill.Unfilled.at(WordValueRefusal.VALUE_TOO_LONG, ValuePosition.ROOT.member('note'))
            conversion.result == new WordConversion.Unconverted(WordValueRefusal.VALUE_TOO_LONG)
            fill.bytes.length == 0
            conversion.bytes.length == 0
        }

        where:
        references << [2, 3]
    }

    def 'one more reference exceeds the source length allowance while the shorter source fits'() {
        given:
        String fitting = tableFootnoteSource(REFERENCES_THAT_FIT)
        String oneMore = tableFootnoteSource(REFERENCES_THAT_FIT + 1)
        int limit = fitting.length()
        assert oneMore.length() > limit
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        WordLimits limits = WordLimitsBuilder.limits(maximumValueCharacters: limit, markdownLimits: MARKDOWN_LIMITS)

        when:
        FillRun fittingFill = FillRun.of(template, TemplateValues.builder().markdown('note', fitting).build(), limits)
        FillRun oneMoreFill = FillRun.of(template, TemplateValues.builder().markdown('note', oneMore).build(), limits)
        ConversionRun fittingConversion = ConversionRun.of(fitting, limits)
        ConversionRun oneMoreConversion = ConversionRun.of(oneMore, limits)

        then:
        verifyAll {
            fittingFill.result instanceof WordFill.Filled
            fittingConversion.result == new WordConversion.Converted()
            oneMoreFill.result == WordFill.Unfilled.at(WordValueRefusal.VALUE_TOO_LONG, ValuePosition.ROOT.member('note'))
            oneMoreConversion.result == new WordConversion.Unconverted(WordValueRefusal.VALUE_TOO_LONG)
            oneMoreFill.bytes.length == 0
            oneMoreConversion.bytes.length == 0
        }
    }

    def 'the delimiter width times the lines of every table together fits the character limit exactly at the bound and every table is converted with its cells'() {
        given:
        String source = shapes.collect { List<Integer> shape -> wideTable(shape[0], shape[1]) }.join('\n\n')
        int limit = shapes.sum { List<Integer> shape -> boundOf(shape[0], shape[1]) } as int
        assert source.length() <= limit
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        WordLimits limits = WordLimitsBuilder.limits(maximumValueCharacters: limit)

        when:
        FillRun fill = FillRun.of(template, TemplateValues.builder().markdown('note', source).build(), limits)
        ConversionRun conversion = ConversionRun.of(source, limits)

        then:
        verifyAll {
            fill.result instanceof WordFill.Filled
            conversion.result == new WordConversion.Converted()
            fill.readback().tables.collect { table -> table.sum { row -> row.size() } } == shapes.collect { shape -> cellsOf(shape[0], shape[1]) }
            conversion.readback().tables.collect { table -> table.sum { row -> row.size() } } == shapes.collect { shape -> cellsOf(shape[0], shape[1]) }
        }

        where:
        shapes << [[[10, 20]], [[10, 10], [10, 10]]]
    }

    def 'the delimiter width times the lines of every table together is returned as too long one cell below the bound with nothing written'() {
        given:
        String source = shapes.collect { List<Integer> shape -> wideTable(shape[0], shape[1]) }.join('\n\n')
        int limit = (shapes.sum { List<Integer> shape -> boundOf(shape[0], shape[1]) } as int) - 1
        assert source.length() <= limit
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        WordLimits limits = WordLimitsBuilder.limits(maximumValueCharacters: limit)

        when:
        FillRun fill = FillRun.of(template, TemplateValues.builder().markdown('note', source).build(), limits)
        ConversionRun conversion = ConversionRun.of(source, limits)

        then:
        verifyAll {
            fill.result == WordFill.Unfilled.at(WordValueRefusal.VALUE_TOO_LONG, ValuePosition.ROOT.member('note'))
            conversion.result == new WordConversion.Unconverted(WordValueRefusal.VALUE_TOO_LONG)
            fill.bytes.length == 0
            conversion.bytes.length == 0
        }

        where:
        shapes << [[[10, 20]], [[4, 100]], [[10, 10], [10, 10]]]
    }

    def 'a narrow table followed without a blank line by a wider table counts at the wider delimiter width and converts at exactly that bound'() {
        given:
        String source = narrowThenWide(ender)
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        WordLimits limits = WordLimitsBuilder.limits(maximumValueCharacters: RUN_BOUND)
        assert source.length() <= RUN_BOUND

        when:
        FillRun fill = FillRun.of(template, TemplateValues.builder().markdown('note', source).build(), limits)
        ConversionRun conversion = ConversionRun.of(source, limits)

        then:
        verifyAll {
            fill.result instanceof WordFill.Filled
            conversion.result == new WordConversion.Converted()
            fill.readback().tables.collect { table -> table.sum { row -> row.size() } } == [NARROW_REAL_CELLS, WIDE_REAL_CELLS]
            conversion.readback().tables.collect { table -> table.sum { row -> row.size() } } == [NARROW_REAL_CELLS, WIDE_REAL_CELLS]
        }

        where:
        ender << ['|', '# h']
    }

    def 'a narrow table followed without a blank line by a wider table is returned as too long one cell below the run bound with nothing written'() {
        given:
        String source = narrowThenWide(ender)
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        WordLimits limits = WordLimitsBuilder.limits(maximumValueCharacters: RUN_BOUND - 1)
        assert source.length() <= RUN_BOUND - 1

        when:
        FillRun fill = FillRun.of(template, TemplateValues.builder().markdown('note', source).build(), limits)
        ConversionRun conversion = ConversionRun.of(source, limits)

        then:
        verifyAll {
            fill.result == WordFill.Unfilled.at(WordValueRefusal.VALUE_TOO_LONG, ValuePosition.ROOT.member('note'))
            conversion.result == new WordConversion.Unconverted(WordValueRefusal.VALUE_TOO_LONG)
            fill.bytes.length == 0
            conversion.bytes.length == 0
        }

        where:
        ender << ['|', '# h']
    }

    def 'a value whose table bound exceeds the call cell ceiling is returned as too long before parsing even when the value limit allows it'() {
        given:
        int side = (int) Math.sqrt(MARKDOWN_LIMITS.maximumTableCells())
        assert (long) side * side == MARKDOWN_LIMITS.maximumTableCells()
        int columns = side
        int bodyRows = side - HEADER_AND_DELIMITER_LINES + 1
        String source = wideTable(columns, bodyRows)
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        WordLimits limits = WordLimitsBuilder.limits(
                maximumValueCharacters: (int) MARKDOWN_LIMITS.maximumTableCells() + 1)
        assert boundOf(columns, bodyRows) > MARKDOWN_LIMITS.maximumTableCells()
        assert source.length() <= MARKDOWN_LIMITS.maximumSourceCharacters()

        when:
        FillRun fill = FillRun.of(template, TemplateValues.builder().markdown('note', source).build(), limits)
        ConversionRun conversion = ConversionRun.of(source, limits)

        then:
        verifyAll {
            fill.result == WordFill.Unfilled.at(WordValueRefusal.VALUE_TOO_LONG, ValuePosition.ROOT.member('note'))
            conversion.result == new WordConversion.Unconverted(WordValueRefusal.VALUE_TOO_LONG)
            fill.bytes.length == 0
            conversion.bytes.length == 0
        }
    }
}
