package org.libprunus.document.word.markdown.content

import static org.libprunus.document.word.markdown.fixture.TableShape.HEADER_AND_DELIMITER_LINES

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.libprunus.document.markdown.MarkdownShape
import org.libprunus.document.markdown.fixture.NestedShape
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import org.libprunus.document.word.fixture.WordLimitsBuilder
import org.libprunus.document.word.inspection.WordLimits
import org.libprunus.document.word.markdown.fixture.WordMarkdownValues
import org.libprunus.document.word.value.WordValueRefusal
import spock.lang.Specification

class MarkdownValuesSpec extends Specification {
    private static final MarkdownLimits MARKDOWN_LIMITS = MarkdownLimits.builder().build()

    private XWPFDocument document = new XWPFDocument()

    def cleanup() {
        document.close()
    }

    private MarkdownValue parse(String markdown, Map<String, Object> limits = [:]) {
        WordMarkdownValues.of(document, WordLimitsBuilder.limits(limits)).parse(markdown)
    }

    private static String wideTable(int columns, int bodyRows) {
        ['|' + 'a|' * columns, '|' + '-|' * columns, *(['x|'] * bodyRows)].join('\n')
    }

    private static int boundOf(int columns, int bodyRows) {
        columns * (bodyRows + HEADER_AND_DELIMITER_LINES)
    }

    private static String paddedDelimiterTable(int columns, int bodyRows) {
        ['a|', '|' + '-|' * columns, *(['x|'] * bodyRows)].join('\n')
    }

    def 'Word keeps cancellation separate from each Markdown resource refusal'() {
        expect:
        MarkdownValues.refusalFor(reason) == expected

        where:
        reason                        || expected
        MarkdownRefusal.SOURCE_LIMIT  || new MarkdownValue.Refused(WordValueRefusal.VALUE_TOO_LONG)
        MarkdownRefusal.TABLE_LIMIT   || new MarkdownValue.Refused(WordValueRefusal.VALUE_TOO_LONG)
        MarkdownRefusal.NESTING_LIMIT || new MarkdownValue.Refused(WordValueRefusal.NESTING_TOO_DEEP)
        MarkdownRefusal.NODE_LIMIT    || new MarkdownValue.Refused(WordValueRefusal.NODE_LIMIT)
        MarkdownRefusal.CANCELLED     || new MarkdownValue.Cancelled()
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
        '| a |\n|---|\n| b |'    || MarkdownShape.BLOCK
        '<div>text</div>'        || MarkdownShape.BLOCK
    }

    def 'a value of exactly the character limit is parsed and one character over is refused as too long'() {
        given:
        Map<String, Object> limits = [maximumValueCharacters: 20]

        expect:
        verifyAll {
            parse('x' * 20, limits) instanceof MarkdownValue.Parsed
            parse('x' * 21, limits) == new MarkdownValue.Refused(WordValueRefusal.VALUE_TOO_LONG)
        }
    }

    def 'a value whose table bound equals the character limit parses and one cell less refuses with or without a leading byte order mark'() {
        given:
        int columns = 10
        int bodyRows = 5
        String source = prefix + wideTable(columns, bodyRows)
        int bound = boundOf(columns, bodyRows)
        assert source.length() < bound - 1

        expect:
        verifyAll {
            parse(source, [maximumValueCharacters: bound]) instanceof MarkdownValue.Parsed
            parse(source, [maximumValueCharacters: bound - 1]) ==
                    new MarkdownValue.Refused(WordValueRefusal.VALUE_TOO_LONG)
        }

        where:
        prefix << ['', '\uFEFF']
    }

    def 'a table past the call cell ceiling is refused as too long even when its source and the Word value limit fit'() {
        given:
        int side = (int) Math.sqrt(MARKDOWN_LIMITS.maximumTableCells())
        assert (long) side * side == MARKDOWN_LIMITS.maximumTableCells()
        int columns = side
        int bodyRows = side - HEADER_AND_DELIMITER_LINES + 1
        String source = wideTable(columns, bodyRows)
        assert boundOf(columns, bodyRows) > MARKDOWN_LIMITS.maximumTableCells()
        assert source.length() <= MARKDOWN_LIMITS.maximumSourceCharacters()

        expect:
        parse(source, [maximumValueCharacters: (int) MARKDOWN_LIMITS.maximumTableCells() + 1]) ==
                new MarkdownValue.Refused(WordValueRefusal.VALUE_TOO_LONG)
    }

    def 'a table whose conservative bound equals the call cell ceiling parses and one more row refuses as too long'() {
        given:
        int side = (int) Math.sqrt(MARKDOWN_LIMITS.maximumTableCells())
        assert (long) side * side == MARKDOWN_LIMITS.maximumTableCells()
        String atCeiling = paddedDelimiterTable(side, side - HEADER_AND_DELIMITER_LINES)
        String pastCeiling = atCeiling + '\nx|'
        assert atCeiling.length() <= MARKDOWN_LIMITS.maximumSourceCharacters()
        assert pastCeiling.length() <= MARKDOWN_LIMITS.maximumSourceCharacters()
        assert side * side == MARKDOWN_LIMITS.maximumTableCells()
        int valueLimit = (int) MARKDOWN_LIMITS.maximumTableCells() + 1

        expect:
        verifyAll {
            parse(atCeiling, [maximumValueCharacters: valueLimit]) instanceof MarkdownValue.Parsed
            parse(pastCeiling, [maximumValueCharacters: valueLimit]) ==
                    new MarkdownValue.Refused(WordValueRefusal.VALUE_TOO_LONG)
        }
    }

    def 'a looser Word nesting limit accepts 32 quote levels and refuses 33'() {
        given:
        Map<String, Object> limits = [maximumNesting: 100]

        expect:
        verifyAll {
            parse('> ' * 32 + 'quote', limits) instanceof MarkdownValue.Parsed
            parse('> ' * 33 + 'quote', limits) == new MarkdownValue.Refused(WordValueRefusal.NESTING_TOO_DEEP)
        }
    }

    def 'lists are parsed up to the shared list depth and refused one level past it, whatever quotes lie between them'() {
        expect:
        verifyAll {
            parse(shape.markdown(fittingDepth), [maximumNesting: 100]) instanceof MarkdownValue.Parsed
            parse(shape.markdown(fittingDepth - 1), [maximumNesting: 100]) instanceof MarkdownValue.Parsed
            parse(shape.markdown(fittingDepth + step), [maximumNesting: 100]) ==
                    new MarkdownValue.Refused(WordValueRefusal.NESTING_TOO_DEEP)
        }

        where:
        shape                        | fittingDepth                      | step
        NestedShape.BULLET_LISTS     | MarkdownLimits.LIST_DEPTH         | 1
        NestedShape.ORDERED_LISTS    | MarkdownLimits.LIST_DEPTH         | 1
        NestedShape.QUOTES_AND_LISTS | 2 * MarkdownLimits.LIST_DEPTH     | 2
        NestedShape.LISTS_AND_QUOTES | 2 * MarkdownLimits.LIST_DEPTH - 1 | 2
    }

    def 'the parsed tree is visited once and every node of the deepest admitted list counts against the node allowance'() {
        given:
        String source = NestedShape.BULLET_LISTS.markdown(MarkdownLimits.LIST_DEPTH)
        int nodesPerLevel = 4
        int nodes = 1 + nodesPerLevel * MarkdownLimits.LIST_DEPTH

        expect:
        verifyAll {
            parse(source, [markdownLimits: MarkdownLimits.builder().maximumNodes(nodes).build()]) instanceof MarkdownValue.Parsed
            parse(source, [markdownLimits: MarkdownLimits.builder().maximumNodes(nodes - 1).build()]) ==
                    new MarkdownValue.Refused(WordValueRefusal.NODE_LIMIT)
        }
    }

    def 'nesting inside a footnote definition counts against the limit'() {
        expect:
        parse('Text[^1].\n\n[^1]: > - deep', [maximumNesting: 1]) ==
                new MarkdownValue.Refused(WordValueRefusal.NESTING_TOO_DEEP)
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
        int bound = source.length()

        expect:
        verifyAll {
            parse(source, [maximumValueCharacters: bound]) instanceof MarkdownValue.Parsed
            parse(source, [maximumValueCharacters: bound - 1]) ==
                    new MarkdownValue.Refused(WordValueRefusal.VALUE_TOO_LONG)
        }
    }

    def 'a value too deep is refused as too deep before its repeated references are counted'() {
        given:
        String source = 'a[^1] b[^1]\n\n[^1]: > - deep'

        expect:
        parse(source, [maximumNesting: 1, maximumValueCharacters: source.length()]) ==
                new MarkdownValue.Refused(WordValueRefusal.NESTING_TOO_DEEP)
    }

    def 'a second value spends the first values shared table allowance but parses on a fresh instance'() {
        given:
        long cellLimit = MARKDOWN_LIMITS.maximumTableCells()
        int side = (int) Math.sqrt(cellLimit)
        assert (long) side * side == cellLimit
        String firstSource = paddedDelimiterTable(side, side - HEADER_AND_DELIMITER_LINES)
        String secondSource = 'a|b\n-|- \nx|y'
        assert firstSource.length() + secondSource.length() < MARKDOWN_LIMITS.maximumTotalCharacters()
        assert firstSource.length() <= MARKDOWN_LIMITS.maximumSourceCharacters()
        assert secondSource.length() <= MARKDOWN_LIMITS.maximumSourceCharacters()
        WordLimits limits = WordLimitsBuilder.limits(maximumValueCharacters: (int) cellLimit + 1)
        MarkdownValues shared = WordMarkdownValues.of(document, limits)
        MarkdownValue first = shared.parse(firstSource)
        MarkdownValue freshControl =
                WordMarkdownValues.of(document, limits).parse(secondSource)

        when:
        MarkdownValue secondOnShared = shared.parse(secondSource)

        then:
        verifyAll {
            first instanceof MarkdownValue.Parsed
            freshControl instanceof MarkdownValue.Parsed
            secondOnShared == new MarkdownValue.Refused(WordValueRefusal.VALUE_TOO_LONG)
        }
    }
}
