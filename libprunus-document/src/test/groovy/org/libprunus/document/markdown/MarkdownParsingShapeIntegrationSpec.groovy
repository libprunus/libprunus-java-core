package org.libprunus.document.markdown

import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import spock.lang.Specification

class MarkdownParsingShapeIntegrationSpec extends Specification {
    private static final List<String> HEADER_CELLS = ['A', 'B']
    private static final String HEADER = '| A | B |'
    private static final String MATCHING_SEPARATOR = '| - | - |'
    private static final String DATA_ROW = '| C | D |'
    private static final String WIDER_SEPARATOR = '| - | - | - |'
    private static final String EXTRA_OPENERS_ROW =
            '| C | D | ' + '['.repeat(MarkdownLimits.PARSER_NESTING) + ' |'

    private static List<Object> children(parent) {
        List<Object> nodes = []
        for (def node = parent.firstChild; node != null; node = node.next) {
            nodes.add(node)
        }
        nodes
    }

    def 'a narrower separator retains the literal paragraph at its exact node allowance'() {
        given:
        String separator = '| - |'
        List<String> lines = [HEADER, separator, DATA_ROW]
        List<List<String>> expectedInline = [
            ['Text', HEADER],
            ['SoftLineBreak', ''],
            ['Text', separator],
            ['SoftLineBreak', ''],
            ['Text', DATA_ROW]
        ]
        List<String> expectedNodeKinds = ['Document', 'Paragraph', 'Text', 'SoftLineBreak',
            'Text', 'SoftLineBreak', 'Text']
        MarkdownBudget budget = MarkdownBudget.create(
                MarkdownLimits.builder().maximumNodes(expectedNodeKinds.size()).build(), { false })

        when:
        MarkdownParse result = MarkdownParsing.parse(lines.join('\n'), budget)

        then:
        MarkdownTree tree = (result as MarkdownParse.Parsed).tree()
        List<Object> blocks = children(tree.root())
        List<List<String>> inline = children(blocks.first()).collect { node ->
            String kind = node.class.simpleName
            [kind, kind == 'Text' ? node.literal : '']
        }
        verifyAll {
            tree.shape() == MarkdownShape.INLINE
            blocks.collect { it.class.simpleName } == ['Paragraph']
            inline == expectedInline
            tree.tableCellBound() == lines.size()
            ([tree.root()] + blocks + children(blocks.first())).collect { it.class.simpleName } ==
                    expectedNodeKinds
        }
    }

    def 'a separator of at least the header width produces header-width rows at the exact node allowance for #dataRow'() {
        given:
        List<String> lines = [HEADER, separator, dataRow]
        List<List<String>> expectedRows = [HEADER_CELLS, expectedDataCells]
        int tableNodes = 1 + 1 + 2 + 2
        int cellNodes = expectedRows.sum { it.size() + it.count { !it.isEmpty() } }
        MarkdownBudget budget = MarkdownBudget.create(
                MarkdownLimits.builder().maximumNodes(tableNodes + cellNodes).build(), { false })

        when:
        MarkdownParse result = MarkdownParsing.parse(lines.join('\n'), budget)

        then:
        MarkdownTree tree = (result as MarkdownParse.Parsed).tree()
        List<Object> blocks = children(tree.root())
        List<Object> sections = children(blocks.first())
        List<Object> rows = sections.collectMany { children(it) }
        List<List<Object>> cells = rows.collect { children(it) }
        List<List<String>> values = cells.collect { row ->
            row.collect { cell -> children(cell).collect { it.literal }.join() }
        }
        verifyAll {
            tree.shape() == MarkdownShape.BLOCK
            blocks.collect { it.class.simpleName } == ['TableBlock']
            sections.collect { it.class.simpleName } == ['TableHead', 'TableBody']
            sections.collect { children(it).collect { row -> row.class.simpleName } } ==
                    [['TableRow'], ['TableRow']]
            cells.collect { row -> row.collect { it.class.simpleName } } ==
                    expectedRows.collect { row -> row.collect { 'TableCell' } }
            values == expectedRows
            tree.tableCellBound() == expectedBound
        }

        where:
        separator          | dataRow             || expectedDataCells | expectedBound
        MATCHING_SEPARATOR | DATA_ROW            || ['C', 'D']        | 6
        MATCHING_SEPARATOR | '| C |'             || ['C', '']         | 6
        MATCHING_SEPARATOR | '| C | D | extra |' || ['C', 'D']        | 6
        WIDER_SEPARATOR    | DATA_ROW            || ['C', 'D']        | 9
        WIDER_SEPARATOR    | EXTRA_OPENERS_ROW   || ['C', 'D']        | 9
    }

    def 'refuses a paragraph or table one node over its own allowance without retaining its source'() {
        given:
        String source = [HEADER, separator, DATA_ROW].join('\n')
        MarkdownBudget budget = MarkdownBudget.create(
                MarkdownLimits.builder().maximumNodes(producedNodes - 1).build(), { false })

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.NODE_LIMIT)
            budget.retainedSourceCharacters() == 0
        }

        where:
        separator          || producedNodes
        '| - |'            || 7
        MATCHING_SEPARATOR || 14
    }
}
