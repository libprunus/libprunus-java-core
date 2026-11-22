package org.libprunus.document.word

import static org.libprunus.document.word.fixture.TableShape.HEADER_AND_DELIMITER_LINES

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.commonmark.ext.gfm.tables.TablesExtension
import org.libprunus.document.word.fixture.WordLimitsBuilder
import spock.lang.Specification

class MarkdownValuesSpec extends Specification {
    private static final int LIMIT_ABOVE_PARSER_CEILING = TablesExtension.DEFAULT_MAX_CELLS * 2
    private static final int CEILING_TABLE_COLUMNS = 1_000

    private XWPFDocument document = new XWPFDocument()

    def cleanup() {
        document.close()
    }

    private MarkdownParse parse(String markdown, Map<String, Object> limits = [:]) {
        new MarkdownValues(document, WordLimitsBuilder.limits(limits)).parse(new NamedValue('note', markdown))
    }

    def 'a value holding at most one paragraph is inline and anything else is a block'() {
        expect:
        parse(markdown).markdown().shape() == expected

        where:
        markdown                 || expected
        ''                       || MarkdownShape.INLINE
        'Plain text.'            || MarkdownShape.INLINE
        '*Plain* and **strong**' || MarkdownShape.INLINE
        '\uFEFFPlain text.'      || MarkdownShape.INLINE
        'a\n\nb'                 || MarkdownShape.BLOCK
        '# Heading'              || MarkdownShape.BLOCK
        '- a'                    || MarkdownShape.BLOCK
        '1. a'                   || MarkdownShape.BLOCK
        '> quote'                || MarkdownShape.BLOCK
        '```\ncode\n```'         || MarkdownShape.BLOCK
        '---'                    || MarkdownShape.BLOCK
        '| a |\n|---|\n| b |'   || MarkdownShape.BLOCK
        '<div>text</div>'        || MarkdownShape.BLOCK
    }

    def 'a value of exactly the character limit is parsed and one character over is refused as too long'() {
        given:
        Map<String, Object> limits = [maximumValueCharacters: 20]

        expect:
        verifyAll {
            parse('x' * 20, limits) instanceof MarkdownParse.Parsed
            parse('x' * 21, limits) == new MarkdownParse.Refused(WordValueRefusal.VALUE_TOO_LONG)
        }
    }

    def 'a value whose tables hold exactly the character limit of cells is parsed and a limit one cell short is too long with or without a leading byte order mark'() {
        given:
        int columns = 10
        int bodyRows = 5
        String source = prefix + ['|' + 'a|' * columns, '|' + '-|' * columns, *(['x'] * bodyRows)].join('\n')
        int cells = columns * (bodyRows + 2)
        assert source.length() < cells - 1

        expect:
        verifyAll {
            parse(source, [maximumValueCharacters: cells]) instanceof MarkdownParse.Parsed
            parse(source, [maximumValueCharacters: cells - 1]) == new MarkdownParse.Refused(WordValueRefusal.VALUE_TOO_LONG)
        }

        where:
        prefix << ['', '\uFEFF']
    }

    def 'a table past the parser cell ceiling is refused as too long even when the character limit allows more and the parser never aborts'() {
        given:
        int columns = 1_000
        int bodyRows = 1_001
        String source = ['|' + 'a|' * columns, '|' + '-|' * columns, *(['x'] * bodyRows)].join('\n')
        assert source.length() <= LIMIT_ABOVE_PARSER_CEILING
        assert columns * (bodyRows + 2) > TablesExtension.DEFAULT_MAX_CELLS

        expect:
        parse(source, [maximumValueCharacters: LIMIT_ABOVE_PARSER_CEILING]) == new MarkdownParse.Refused(WordValueRefusal.VALUE_TOO_LONG)
    }

    def 'a table whose bound is exactly the parser cell ceiling is parsed when the character limit allows it and one more row is refused as too long'() {
        given:
        int columns = CEILING_TABLE_COLUMNS
        int ceilingBodyRows = TablesExtension.DEFAULT_MAX_CELLS.intdiv(columns) - HEADER_AND_DELIMITER_LINES
        String atCeiling = ['|' + 'a|' * columns, '|' + '-|' * columns, *(['x'] * ceilingBodyRows)].join('\n')
        String pastCeiling = atCeiling + '\nx'
        assert columns * (ceilingBodyRows + HEADER_AND_DELIMITER_LINES) == TablesExtension.DEFAULT_MAX_CELLS
        assert pastCeiling.length() <= LIMIT_ABOVE_PARSER_CEILING

        expect:
        verifyAll {
            parse(atCeiling, [maximumValueCharacters: LIMIT_ABOVE_PARSER_CEILING]) instanceof MarkdownParse.Parsed
            parse(pastCeiling, [maximumValueCharacters: LIMIT_ABOVE_PARSER_CEILING]) == new MarkdownParse.Refused(WordValueRefusal.VALUE_TOO_LONG)
        }
    }

    def 'nesting inside a footnote definition counts against the limit'() {
        expect:
        parse('Text[^1].\n\n[^1]: > - deep', [maximumNesting: 1]) == new MarkdownParse.Refused(WordValueRefusal.NESTING_TOO_DEEP)
    }

    def 'a value holding a footnote reference with its definition is a block that holds footnotes and a value without one is not'() {
        when:
        ParsedMarkdown parsed = parse(markdown).markdown()

        then:
        verifyAll {
            parsed.holdsFootnotes() == expectedHolds
            parsed.shape() == expectedShape
        }

        where:
        markdown                         || expectedHolds | expectedShape
        'Plain text.'                    || false         | MarkdownShape.INLINE
        'Alpha[^1].\n\n[^1]: Note.'      || true          | MarkdownShape.BLOCK
        'Alpha.\n\n[^1]: Unused.'        || false         | MarkdownShape.BLOCK
        '[^1]: Unused.'                  || false         | MarkdownShape.BLOCK
        '[ref]: https://example.org/x'   || false         | MarkdownShape.BLOCK
        'Alpha[^missing].'               || false         | MarkdownShape.INLINE
    }

    def 'one leading byte order mark is dropped before parsing and a second one is text'() {
        given:
        String mark = String.valueOf((char) 0xFEFF)

        expect:
        verifyAll {
            parse(mark + '# Heading').markdown().tree.firstChild instanceof org.commonmark.node.Heading
            parse(mark + mark + '# Heading').markdown().tree.firstChild instanceof org.commonmark.node.Paragraph
            parse(mark + mark + '# Heading').markdown().tree.firstChild.firstChild.literal == mark + '# Heading'
        }
    }

    def 'a value of exactly the character limit counts its repeated references against the limit and one more character is too long'() {
        given:
        String source = 'x[^1] y[^1] z[^1]\n\n[^1]: Note.'
        int bound = source.length() + 2 * '[^1]: Note.'.length()

        expect:
        verifyAll {
            parse(source, [maximumValueCharacters: bound]) instanceof MarkdownParse.Parsed
            parse(source, [maximumValueCharacters: bound - 1]) == new MarkdownParse.Refused(WordValueRefusal.VALUE_TOO_LONG)
        }
    }

    def 'a value too deep is refused as too deep before its repeated references are counted'() {
        given:
        String source = 'a[^1] b[^1]\n\n[^1]: > - deep'

        expect:
        parse(source, [maximumNesting: 1, maximumValueCharacters: source.length()]) ==
                new MarkdownParse.Refused(WordValueRefusal.NESTING_TOO_DEEP)
    }
}
