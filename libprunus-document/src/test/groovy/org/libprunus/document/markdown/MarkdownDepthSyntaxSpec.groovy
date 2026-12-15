package org.libprunus.document.markdown

import org.commonmark.node.BlockQuote
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Heading
import org.commonmark.node.ListBlock
import org.commonmark.node.Node
import org.commonmark.node.Paragraph
import org.commonmark.node.ThematicBreak
import org.libprunus.document.markdown.fixture.ReferenceParsing
import spock.lang.Specification

class MarkdownDepthSyntaxSpec extends Specification {
    private static final String PARAGRAPH_PREFIX = 'paragraph\n'
    private static final String OPEN_FENCE_WITH_BODY = '````\nbody\n'
    private static final int OPEN_FENCE_LENGTH = 4

    def 'reads the same text unit as the parser for #scenario'() {
        given:
        String source = 'a' + unit + 'b'
        MarkdownDepthSyntax syntax = new MarkdownDepthSyntax(source)
        Node text = ReferenceParsing.parse(source).firstChild.firstChild

        when:
        char actual = syntax.readUnit(1)

        then:
        verifyAll {
            actual == (expected as char)
            text.literal == 'a' + actual + 'b'
        }

        where:
        scenario       | unit     || expected
        'NUL_REPLACED' | '\u0000' || '�'
        'LETTER_KEPT'  | 'x'      || 'x'
    }

    def 'finds content after revisiting an earlier column without retaining stale whitespace'() {
        given:
        MarkdownDepthSyntax syntax = line(source)
        syntax.moveToIndex(cachedAt)
        syntax.findNonSpace()

        when:
        columns.each { target ->
            syntax.moveToColumn(target)
            syntax.findNonSpace()
        }

        then:
        [syntax.index, syntax.column, syntax.nonSpace, syntax.nonSpaceColumn, syntax.indent,
         syntax.first.toString()] == cursor

        where:
        source    | cachedAt | columns || cursor
        '>\tx'    | 2        | [3]     || [1, 3, 2, 4, 1, 'x']
        '>>\t>x'  | 4        | [4]     || [3, 4, 3, 4, 0, '>']
        '>>\t>x'  | 4        | [4, 3]  || [2, 3, 3, 4, 1, '>']
    }

    def 'keeps a partial tab at the same index and clears it when moving past the tab'() {
        given:
        MarkdownDepthSyntax syntax = line('>\tx')
        syntax.moveToColumn(2)

        when:
        syntax.moveToIndex(target)

        then:
        [syntax.index, syntax.column, syntax.contentStart(), syntax.virtualSpaces()] == cursor

        where:
        target || cursor
        1      || [1, 2, 2, 2]
        2      || [2, 4, 2, 0]
        3      || [3, 5, 3, 0]
    }

    def 'recognizes a quote marker at the indentation where the parser opens a quote'() {
        given:
        MarkdownDepthSyntax syntax = line(source)
        Node block = ReferenceParsing.parse(source).firstChild

        when:
        boolean quote = syntax.quote()

        then:
        verifyAll {
            quote == expected
            quote == (block instanceof BlockQuote)
        }

        where:
        source       || expected
        '>'          || true
        '   > item'  || true
        '    > item' || false
        'text'       || false
        ''           || false
    }

    def 'consumes only the quote marker and one optional space and preserves a partial tab'() {
        given:
        MarkdownDepthSyntax syntax = line(source)
        Node quote = ReferenceParsing.parse(source).firstChild

        when:
        int column = syntax.quoteColumn()
        syntax.moveToColumn(column)

        then:
        verifyAll {
            [column, syntax.contentStart(), syntax.virtualSpaces()] == cursor
            quote instanceof BlockQuote
            quote.firstChild?.firstChild?.literal == text
        }

        where:
        source  || cursor    | text
        '>'     || [1, 1, 0] | null
        '>x'    || [1, 1, 0] | 'x'
        '> x'   || [2, 2, 0] | 'x'
        '>\tx'  || [2, 2, 2] | 'x'
        '  > x' || [4, 4, 0] | 'x'
    }

    def 'recognizes list markers and computes the item content column under paragraph interruption rules'() {
        given:
        MarkdownDepthSyntax syntax = line(source)
        Node candidate = ReferenceParsing.parse(prefix + source).lastChild

        when:
        boolean list = syntax.list(!prefix.isEmpty())
        List marker = list ? [Character.toString(syntax.listMarker), syntax.listContentColumn] : []

        then:
        verifyAll {
            list == !expected.isEmpty()
            marker == expected
            list == (candidate instanceof ListBlock)
        }

        where:
        source               | prefix           || expected
        '- item'             | ''               || ['-', 2]
        '+ item'             | PARAGRAPH_PREFIX || ['+', 2]
        '* item'             | ''               || ['*', 2]
        '-'                  | ''               || ['-', 2]
        '-'                  | PARAGRAPH_PREFIX || []
        '-\titem'            | ''               || ['-', 4]
        '-    item'          | ''               || ['-', 5]
        '-     item'         | ''               || ['-', 2]
        '-     '             | ''               || ['-', 2]
        '    - item'         | ''               || []
        '-attached'          | ''               || []
        'ordinary'           | ''               || []
        '1'                  | ''               || []
        '123x item'          | ''               || []
        '1.attached'         | ''               || []
        '1.'                 | ''               || ['.', 3]
        '1.'                 | PARAGRAPH_PREFIX || []
        '1. item'            | PARAGRAPH_PREFIX || ['.', 3]
        '01) item'           | PARAGRAPH_PREFIX || [')', 4]
        '2) item'            | PARAGRAPH_PREFIX || []
        '0. item'            | ''               || ['.', 3]
        '   9)\titem'        | ''               || [')', 8]
        '123456789. item'    | ''               || ['.', 11]
        '1234567890. item'   | ''               || []
    }

    def 'recognizes a footnote definition only when a nonempty label is followed by a colon'() {
        given:
        MarkdownDepthSyntax syntax = line(source)
        Node block = ReferenceParsing.parse(source).firstChild

        when:
        boolean footnote = syntax.footnote()
        String content = footnote ? source.substring(syntax.markerEnd) : null

        then:
        verifyAll {
            content == expectedContent
            footnote == (block?.class?.simpleName == 'FootnoteDefinition')
        }

        where:
        source           || expectedContent
        '[^a]: note'     || 'note'
        '[^a]:\t  note'  || 'note'
        '    [^a]: note' || null
        '['              || null
        '[a]: note'      || null
        '[^]: note'      || null
        '[^a]'           || null
        '[^a] note'      || null
        '[^a b]: note'   || null
        '[^a\tb]: note'  || null
        '[^open'         || null
    }

    def 'finds the content offset only for ATX headings that the parser recognizes'() {
        given:
        MarkdownDepthSyntax syntax = line(source)
        Node block = ReferenceParsing.parse(source).firstChild

        when:
        boolean heading = syntax.atxHeading()
        int contentStart = heading ? syntax.markerEnd : -1

        then:
        verifyAll {
            contentStart == expectedStart
            heading == (block instanceof Heading)
        }

        where:
        source         || expectedStart
        '#'            || 1
        '######'       || 6
        '## \t word'   || 5
        '   ### word'  || 7
        '####### word' || -1
        '##word'       || -1
        '    # word'   || -1
        'word'         || -1
    }

    def 'keeps embedded hashes and removes only the final eligible ATX closing run'() {
        given:
        MarkdownDepthSyntax syntax = line(source)
        syntax.atxHeading()
        Node heading = ReferenceParsing.parse(source).firstChild

        when:
        String retained = source.substring(syntax.markerEnd, syntax.atxContentEnd())

        then:
        verifyAll {
            retained == expectedRange
            retained.stripTrailing() == (heading.firstChild?.literal ?: '')
        }

        where:
        source                || expectedRange
        '## title  '          || 'title'
        '## title\t###\t'     || 'title'
        '## title###'         || 'title###'
        '## title ###more'    || 'title ###more'
        '## title ### more'   || 'title ### more'
        '## title ##  ## '    || 'title ##  '
        '## ###'              || ''
        '##'                  || ''
    }

    def 'recognizes Setext underlines that convert the preceding paragraph into a heading'() {
        given:
        MarkdownDepthSyntax syntax = line(source)
        Node block = ReferenceParsing.parse('Title\n' + source).firstChild

        when:
        boolean heading = syntax.setextHeading()

        then:
        verifyAll {
            heading == expected
            heading == (block instanceof Heading)
        }

        where:
        source    || expected
        '-'       || true
        '=== \t'  || true
        '   --'   || true
        '    ---' || false
        '= ='     || false
        '- x'     || false
        '*'       || false
    }

    def 'recognizes the opening fence and excludes backticks from a backtick info string'() {
        given:
        MarkdownDepthSyntax syntax = line(source)
        Node block = ReferenceParsing.parse(source).firstChild

        when:
        boolean fence = syntax.fence()
        int length = fence ? syntax.markerEnd - syntax.nonSpace : 0

        then:
        verifyAll {
            length == expectedLength
            fence == (block instanceof FencedCodeBlock)
        }

        where:
        source                || expectedLength
        '```'                 || 3
        '   ```` language'    || 4
        '~~~ language `here`' || 3
        '``` language `here`' || 0
        '``'                  || 0
        '~~'                  || 0
        '    ```'             || 0
        'ordinary'            || 0
    }

    def 'closes a fence only with a matching run at least as long and no trailing content'() {
        given:
        MarkdownDepthSyntax syntax = line(candidate)
        Node block = ReferenceParsing.parse(OPEN_FENCE_WITH_BODY + candidate + '\nOutside').firstChild

        when:
        boolean closes = syntax.closesFence('`' as char, OPEN_FENCE_LENGTH)

        then:
        verifyAll {
            closes == expected
            block instanceof FencedCodeBlock
            closes == (block.next instanceof Paragraph)
        }

        where:
        candidate    || expected
        '````'       || true
        '  `````\t'  || true
        '```'        || false
        '~~~~'       || false
        '    ````'   || false
        '```` extra' || false
    }

    def 'recognizes a thematic break only for three matching markers separated by horizontal whitespace'() {
        given:
        MarkdownDepthSyntax syntax = line(source)
        Node block = ReferenceParsing.parse(source).firstChild

        when:
        boolean thematicBreak = syntax.thematicBreak()

        then:
        verifyAll {
            thematicBreak == expected
            thematicBreak == (block instanceof ThematicBreak)
        }

        where:
        source      || expected
        '---'       || true
        '_ \t_ _'   || true
        '* * * '    || true
        '  *****'   || true
        '    ---'   || false
        '--'        || false
        '- _ -'     || false
        '___text'   || false
        '+ + +'     || false
    }

    def 'distinguishes indentation whitespace from regex whitespace for #scenario'() {
        given:
        char character = unit as char

        when:
        List<Boolean> whitespace = [MarkdownDepthSyntax.space(character), MarkdownDepthSyntax.regexSpace(character)]

        then:
        whitespace == [horizontal, regex]

        where:
        unit     || horizontal | regex
        ' '      || true       | true
        '\t'     || true       | true
        '\n'     || false      | true
        '\u000B' || false      | true
        '\f'     || false      | true
        '\r'     || false      | true
        '\u000E' || false      | false
        '\u0085' || false      | false
        'x'      || false      | false

        scenario = 'U+' + Integer.toHexString(unit.codePointAt(0))
    }

    private static MarkdownDepthSyntax line(String source) {
        MarkdownDepthSyntax syntax = new MarkdownDepthSyntax(source)
        syntax.beginLine(0, source.length())
        syntax.findNonSpace()
        return syntax
    }
}
