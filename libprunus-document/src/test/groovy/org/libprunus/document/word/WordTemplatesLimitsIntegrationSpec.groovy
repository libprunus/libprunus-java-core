package org.libprunus.document.word

import static org.libprunus.document.word.fixture.TableShape.HEADER_AND_DELIMITER_LINES

import org.commonmark.ext.gfm.tables.TablesExtension
import org.libprunus.document.template.TemplateValues
import org.libprunus.document.word.fixture.ConversionRun
import org.libprunus.document.word.fixture.FillRun
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.fixture.PartValues
import org.libprunus.document.word.fixture.RenderPath
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.fixture.WordReadback
import org.libprunus.document.word.fixture.WordTemplateBuilder
import spock.lang.Specification

class WordTemplatesLimitsIntegrationSpec extends Specification {
    private static final int REFERENCES = 20
    private static final int DEFINITION_LENGTH = 50
    private static final int PARSER_CELL_LIMIT_COLUMNS = 1_000
    private static final int PARSER_CELL_LIMIT_BODY_ROWS = 1_001
    private static final int NARROW_COLUMNS = 2
    private static final int WIDE_COLUMNS = 6
    private static final int WIDE_BODY_ROWS = 20
    private static final int NARROW_BODY_ROWS = 1
    private static final int NARROW_TABLE_LINES = NARROW_BODY_ROWS + HEADER_AND_DELIMITER_LINES
    private static final int ENDER_LINES = 1
    private static final int NARROW_REAL_CELLS = NARROW_COLUMNS * (NARROW_BODY_ROWS + 1)
    private static final int WIDE_REAL_CELLS = WIDE_COLUMNS * (WIDE_BODY_ROWS + 1)
    private static final int RUN_REAL_CELLS = NARROW_REAL_CELLS + WIDE_REAL_CELLS
    private static final int FOOTNOTE_TABLE_COLUMNS = 40
    private static final int FOOTNOTE_TABLE_BODY_ROWS = 8
    private static final int FOOTNOTE_TABLE_BOUND = FOOTNOTE_TABLE_COLUMNS * (FOOTNOTE_TABLE_BODY_ROWS + HEADER_AND_DELIMITER_LINES)
    private static final int FOOTNOTE_TABLE_CELLS = FOOTNOTE_TABLE_COLUMNS * (FOOTNOTE_TABLE_BODY_ROWS + 1)
    private static final int REFERENCES_THAT_FIT = 2
    private static final int RUN_BOUND = WIDE_COLUMNS * (NARROW_TABLE_LINES + ENDER_LINES + HEADER_AND_DELIMITER_LINES + WIDE_BODY_ROWS)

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
        '[^1]: lead\n\n' + wideTable(FOOTNOTE_TABLE_COLUMNS, FOOTNOTE_TABLE_BODY_ROWS).readLines().collect { '    ' + it }.join('\n')
    }

    private static String tableFootnoteSource(int references) {
        (['x[^1]'] * references).join(' ') + '\n\n' + tableDefinitionSource()
    }

    private static String wideTable(int columns, int bodyRows) {
        ['|' + 'a|' * columns, '|' + '-|' * columns, *(['x'] * bodyRows)].join('\n')
    }

    private static List<List<Integer>> footnoteTableCells(byte[] docx) {
        OutputPackage.referencedFootnoteOutlines(docx).collect { List<String> outline ->
            outline.findAll { String block -> block.startsWith('T:') }.collect { String table -> table.substring(2).split('\\|', -1).length }
        }
    }

    private static int cellsOf(int columns, int bodyRows) {
        columns * (bodyRows + 1)
    }

    private static int boundOf(int columns, int bodyRows) {
        columns * (bodyRows + 2)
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
            run.result == new WordFill.Filled()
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
            run.result == new WordFill.Unfilled(WordValueRefusal.TOO_MANY_ITEMS, value)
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
            run.result == new WordFill.Filled()
            run.readback().bodyTexts() == ['l1', 'l2', 'between', 'l1', 'l2']
        }
    }

    def 'a part repeated in the template counts its items once per occurrence and one item more is too many'() {
        when:
        FillRun run = FillRun.of(repeatedPartTemplate(), lines(3), WordLimitsBuilder.limits(maximumItems: 4))

        then:
        verifyAll {
            run.result == new WordFill.Unfilled(WordValueRefusal.TOO_MANY_ITEMS, 'lines')
            run.bytes.length == 0
        }
    }

    def 'footnote references whose copies fit the character limit are rendered as Word footnotes holding their definition and no label is left'() {
        given:
        String source = sourceWithReferences(REFERENCES)
        int limit = source.length() + definitionSource().length() * (REFERENCES - 1)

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

    def 'the value plus the definition once for every reference after the first fits the character limit exactly at the bound and both renderings keep every footnote'() {
        given:
        String source = sourceWithReferences(references)
        int bound = source.length() + definitionSource().length() * (references - 1)
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        WordLimits limits = WordLimitsBuilder.limits(maximumValueCharacters: bound)

        when:
        FillRun fill = FillRun.of(template, TemplateValues.builder().markdown('note', source).build(), limits)
        ConversionRun conversion = ConversionRun.of(source, limits)

        then:
        verifyAll {
            fill.result == new WordFill.Filled()
            conversion.result == new WordConversion.Converted()
            fill.readback().footnotes.size() == references
            conversion.readback().footnotes.size() == references
        }

        where:
        references << [2, 5]
    }

    def 'the value plus the definition once for every reference after the first is returned as too long one character below the bound with nothing written'() {
        given:
        String source = sourceWithReferences(references)
        int bound = source.length() + definitionSource().length() * (references - 1)
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        WordLimits limits = WordLimitsBuilder.limits(maximumValueCharacters: bound - 1)

        when:
        FillRun fill = FillRun.of(template, TemplateValues.builder().markdown('note', source).build(), limits)
        ConversionRun conversion = ConversionRun.of(source, limits)

        then:
        verifyAll {
            fill.result == new WordFill.Unfilled(WordValueRefusal.VALUE_TOO_LONG, 'note')
            conversion.result == new WordConversion.Unconverted(WordValueRefusal.VALUE_TOO_LONG)
            fill.bytes.length == 0
            conversion.bytes.length == 0
        }

        where:
        references << [2, 5]
    }

    def 'footnote copies of a table definition fit the character limit exactly at the cells of the source plus the cells of every copy and every converted footnote keeps its table'() {
        given:
        String source = tableFootnoteSource(references)
        int limit = references * FOOTNOTE_TABLE_BOUND
        assert source.length() + tableDefinitionSource().length() * (references - 1) <= limit
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        WordLimits limits = WordLimitsBuilder.limits(maximumValueCharacters: limit)

        when:
        FillRun fill = FillRun.of(template, TemplateValues.builder().markdown('note', source).build(), limits)
        ConversionRun conversion = ConversionRun.of(source, limits)

        then:
        verifyAll {
            fill.result == new WordFill.Filled()
            conversion.result == new WordConversion.Converted()
            fill.readback().footnotes.size() == references
            conversion.readback().footnotes.size() == references
            footnoteTableCells(fill.bytes) == [[FOOTNOTE_TABLE_CELLS]] * references
            footnoteTableCells(conversion.bytes) == [[FOOTNOTE_TABLE_CELLS]] * references
        }

        where:
        references << [2, 3]
    }

    def 'footnote copies of a table definition are returned as too long one cell below the cells of the source plus the cells of every copy with nothing written'() {
        given:
        String source = tableFootnoteSource(references)
        int limit = references * FOOTNOTE_TABLE_BOUND - 1
        assert source.length() + tableDefinitionSource().length() * (references - 1) <= limit
        assert FOOTNOTE_TABLE_BOUND <= limit
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        WordLimits limits = WordLimitsBuilder.limits(maximumValueCharacters: limit)

        when:
        FillRun fill = FillRun.of(template, TemplateValues.builder().markdown('note', source).build(), limits)
        ConversionRun conversion = ConversionRun.of(source, limits)

        then:
        verifyAll {
            fill.result == new WordFill.Unfilled(WordValueRefusal.VALUE_TOO_LONG, 'note')
            conversion.result == new WordConversion.Unconverted(WordValueRefusal.VALUE_TOO_LONG)
            fill.bytes.length == 0
            conversion.bytes.length == 0
        }

        where:
        references << [2, 3]
    }

    def 'one more reference to a table definition than the limit has room for copies is returned as too long and one reference fewer converts'() {
        given:
        int limit = REFERENCES_THAT_FIT * FOOTNOTE_TABLE_BOUND
        String fitting = tableFootnoteSource(REFERENCES_THAT_FIT)
        String oneMore = tableFootnoteSource(REFERENCES_THAT_FIT + 1)
        assert oneMore.length() + tableDefinitionSource().length() * REFERENCES_THAT_FIT <= limit
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        WordLimits limits = WordLimitsBuilder.limits(maximumValueCharacters: limit)

        when:
        FillRun fittingFill = FillRun.of(template, TemplateValues.builder().markdown('note', fitting).build(), limits)
        FillRun oneMoreFill = FillRun.of(template, TemplateValues.builder().markdown('note', oneMore).build(), limits)
        ConversionRun fittingConversion = ConversionRun.of(fitting, limits)
        ConversionRun oneMoreConversion = ConversionRun.of(oneMore, limits)

        then:
        verifyAll {
            fittingFill.result == new WordFill.Filled()
            fittingConversion.result == new WordConversion.Converted()
            oneMoreFill.result == new WordFill.Unfilled(WordValueRefusal.VALUE_TOO_LONG, 'note')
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
            fill.result == new WordFill.Filled()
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
            fill.result == new WordFill.Unfilled(WordValueRefusal.VALUE_TOO_LONG, 'note')
            conversion.result == new WordConversion.Unconverted(WordValueRefusal.VALUE_TOO_LONG)
            fill.bytes.length == 0
            conversion.bytes.length == 0
        }

        where:
        shapes << [[[10, 20]], [[3, 100]], [[10, 10], [10, 10]]]
    }

    def 'a narrow table followed without a blank line by a wider table counts at the wider width and the run converts at exactly that bound'() {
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
            fill.result == new WordFill.Filled()
            conversion.result == new WordConversion.Converted()
            fill.readback().tables.collect { table -> table.sum { row -> row.size() } } == [NARROW_REAL_CELLS, WIDE_REAL_CELLS]
            conversion.readback().tables.collect { table -> table.sum { row -> row.size() } } == [NARROW_REAL_CELLS, WIDE_REAL_CELLS]
        }

        where:
        ender << ['|', '# h']
    }

    def 'a narrow table followed without a blank line by a wider table counts at the wider width and the run is returned as too long below that bound with nothing written'() {
        given:
        String source = narrowThenWide(ender)
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        WordLimits limits = WordLimitsBuilder.limits(maximumValueCharacters: RUN_REAL_CELLS - 1)
        assert source.length() <= RUN_REAL_CELLS - 1

        when:
        FillRun fill = FillRun.of(template, TemplateValues.builder().markdown('note', source).build(), limits)
        ConversionRun conversion = ConversionRun.of(source, limits)

        then:
        verifyAll {
            fill.result == new WordFill.Unfilled(WordValueRefusal.VALUE_TOO_LONG, 'note')
            conversion.result == new WordConversion.Unconverted(WordValueRefusal.VALUE_TOO_LONG)
            fill.bytes.length == 0
            conversion.bytes.length == 0
        }

        where:
        ender << ['|', '# h']
    }

    def 'a value whose table bound exceeds the parser ceiling is returned as too long and nothing is written even when the character limit is above the ceiling'() {
        given:
        String source = wideTable(PARSER_CELL_LIMIT_COLUMNS, PARSER_CELL_LIMIT_BODY_ROWS)
        byte[] template = WordTemplateBuilder.template().paragraph('{{note}}').build()
        WordLimits limits = WordLimitsBuilder.limits(maximumValueCharacters: TablesExtension.DEFAULT_MAX_CELLS * 2)
        assert boundOf(PARSER_CELL_LIMIT_COLUMNS, PARSER_CELL_LIMIT_BODY_ROWS) > TablesExtension.DEFAULT_MAX_CELLS
        assert source.length() <= limits.maximumValueCharacters()

        when:
        FillRun fill = FillRun.of(template, TemplateValues.builder().markdown('note', source).build(), limits)
        ConversionRun conversion = ConversionRun.of(source, limits)

        then:
        verifyAll {
            fill.result == new WordFill.Unfilled(WordValueRefusal.VALUE_TOO_LONG, 'note')
            conversion.result == new WordConversion.Unconverted(WordValueRefusal.VALUE_TOO_LONG)
            fill.bytes.length == 0
            conversion.bytes.length == 0
        }
    }
}
