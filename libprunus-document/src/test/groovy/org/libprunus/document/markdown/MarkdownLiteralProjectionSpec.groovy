package org.libprunus.document.markdown

import static org.libprunus.document.markdown.fixture.MarkdownSourceFixtures.*

import org.commonmark.node.Code
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Text
import spock.lang.Specification

class MarkdownLiteralProjectionSpec extends Specification {
    def 'literal coordinates map back to the whole escape or entity without consuming adjacent text'() {
        given:
        def start = source.indexOf(spelling)
        def tree = parse(source)
        def node = descendants(tree.root()).find { it instanceof Text && it.literal == literal }
        def projection = MarkdownLiteralProjection.create(tree.source(), node, node.sourceSpans, inTable)

        when:
        def range = projection.locate(start, start + spelling.length(), new MarkdownEntities())

        then:
        verifyAll {
            range == new MarkdownLiteralProjection.Range(literalStart, literalStart + visible.length())
            node.literal.substring(range.start(), range.endExclusive()) == visible
            projection.sourceAt(range.endExclusive()) == start + spelling.length()
        }

        where:
        source                                         | spelling           | literal            | inTable || literalStart | visible
        'a &#x1F600; z'                                | '&#x1F600;'        | 'a 😀 z'           | false   || 2            | '😀'
        'a &unknown; z'                                | '&unknown;'        | 'a &unknown; z'    | false   || 2            | '&unknown;'
        'a &#128512; z'                                | '&#128512;'        | 'a 😀 z'           | false   || 2            | '😀'
        'a \\* z'                                     | '\\*'             | 'a * z'            | false   || 2            | '*'
        '| key |\n| --- |\n| a\\| z |'                | '\\|'             | 'a| z'             | true    || 1            | '|'
    }

    def 'a point inside a source escape cannot become a literal insertion boundary'() {
        given:
        def tree = parse('a &amp; z')
        def node = descendants(tree.root()).find { it instanceof Text }
        def projection = MarkdownLiteralProjection.create(tree.source(), node, node.sourceSpans, false)

        when:
        def range = projection.locate(start, end, new MarkdownEntities())

        then:
        range == null

        where:
        start | end
        2     | 4
        4     | 7
    }

    def 'the coordinate inside #kind stays within the actual code body'() {
        given:
        def tree = parse(source)
        def node = descendants(tree.root()).find { kind.isInstance(it) }
        def spans = node.sourceSpans
        if (inTable) {
            def cell = node.parent
            def offsets = new MarkdownInsertions.TableOffsets(tree.source(), cell.sourceSpans.first())
            spans = [offsets.original(spans.first())]
        }
        def projection = MarkdownLiteralProjection.create(tree.source(), node, spans, inTable)
        def start = source.indexOf('slot')

        when:
        def range = projection.locate(start, start + 'slot'.length(), new MarkdownEntities())

        then:
        verifyAll {
            range.start() == literalStart
            node.literal.substring(range.start(), range.endExclusive()) == 'slot'
            projection.sourceAt(range.endExclusive()) == start + 'slot'.length()
        }

        where:
        kind              | source                                 | inTable || literalStart
        Code              | 'a `` `slot` `` b'                     | false   || 1
        Code              | '| key |\n| --- |\n| `a\\|slot` |'     | true    || 2
        FencedCodeBlock   | '  ```\n  head\n  slot\n  ```'       | false   || 5
        FencedCodeBlock   | '  ~~~\n  head\n  slot'              | false   || 5
        IndentedCodeBlock | '    head\n    slot'                  | false   || 5
    }
}
