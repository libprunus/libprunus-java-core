package org.libprunus.document.markdown

import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.node.Block
import org.commonmark.node.BlockQuote
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.ListBlock
import org.commonmark.node.Node
import org.commonmark.node.SourceSpan
import org.libprunus.document.markdown.fixture.NestedShape
import org.libprunus.document.markdown.fixture.ReferenceParsing
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import spock.lang.Specification

class MarkdownDepthBoundSpec extends Specification {
    private static final int CONTAINER_NESTING = MarkdownLimits.NESTING
    private static final int LIST_BOUND = MarkdownLimits.LIST_DEPTH
    private static final int PARSER_BOUND = MarkdownLimits.PARSER_NESTING
    private static final int DEFAULT_BLOCK_PARSER_CAP = 512
    private static final int TIGHTENED_BOUND = 3
    private static final int SIBLING_BOUND = 1
    private static final int SIBLING_ITEM_COUNT = 260
    private static final int NO_CLOSING_FENCE = -1
    private static final int DOCUMENT_PARSERS = 1
    private static final int LIST_START_PARSERS = 2
    private static final int PARAGRAPH_PARSERS = 1
    private static final String DIFFERENT_KIND_SIBLINGS = '> a\n\n- b\n\n> c\n\n1. d'
    private static final MarkdownLimits DEFAULT_LIMITS = MarkdownLimits.builder().build()
    private static final MarkdownLimits TIGHTENED_LIMITS = limitsFor(TIGHTENED_BOUND)
    private static final MarkdownLimits SIBLING_LIMITS = limitsFor(SIBLING_BOUND)
    private static final MarkdownDepthPreflight WITHIN = new MarkdownDepthPreflight.Within()
    private static final MarkdownDepthPreflight NESTING_REFUSAL =
            new MarkdownDepthPreflight.Refused(MarkdownRefusal.NESTING_LIMIT)

    def 'checks the first excess container, list, or block parser depth for #scenario'() {
        when:
        MarkdownDepthPreflight result = MarkdownDepthBound.of(source, limits)

        then:
        result == expected

        where:
        scenario                  | source                                                | limits  || expected
        'default container fits'     | NestedShape.QUOTES.markdown(CONTAINER_NESTING)              | DEFAULT_LIMITS    || WITHIN
        'default container excess'   | NestedShape.QUOTES.markdown(CONTAINER_NESTING + 1)          | DEFAULT_LIMITS    || NESTING_REFUSAL
        'tightened container fits'   | NestedShape.QUOTES.markdown(TIGHTENED_BOUND)           | TIGHTENED_LIMITS || WITHIN
        'tightened container excess' | NestedShape.QUOTES.markdown(TIGHTENED_BOUND + 1)       | TIGHTENED_LIMITS || NESTING_REFUSAL
        'list depth fits'         | NestedShape.BULLET_LISTS.markdown(LIST_BOUND)          | DEFAULT_LIMITS    || WITHIN
        'list past Word numbering depth' | NestedShape.BULLET_LISTS.markdown(LIST_BOUND + 1) | DEFAULT_LIMITS || WITHIN
        'open parsers fit'        | NestedShape.footnoteDefinitions(PARSER_BOUND - 3)      | DEFAULT_LIMITS    || WITHIN
        'open parsers excess'     | NestedShape.footnoteDefinitions(PARSER_BOUND - 2)      | DEFAULT_LIMITS    || NESTING_REFUSAL
    }

    def 'Word preflight applies its own list numbering depth within the general container limit'() {
        expect:
        MarkdownDepthBound.forWord(NestedShape.BULLET_LISTS.markdown(LIST_BOUND), DEFAULT_LIMITS) == WITHIN
        MarkdownDepthBound.forWord(NestedShape.BULLET_LISTS.markdown(LIST_BOUND + 1), DEFAULT_LIMITS) == NESTING_REFUSAL
    }

    def 'accepts every nested shape at its container nesting limit and refuses one more level'() {
        given:
        String source = shape.markdown(limit + extraLevels)

        when:
        MarkdownDepthPreflight result = MarkdownDepthBound.of(source, limitsFor(limit))

        then:
        result == expected

        where:
        [shape, limit, boundary] << [
                NestedShape.values().toList(), [1, 2, 3], [[0, WITHIN], [1, NESTING_REFUSAL]]
        ].combinations()
        extraLevels = boundary[0]
        expected = boundary[1]
    }

    def 'accepts an empty source and different kinds of sibling containers within a bound of one'() {
        given:
        Node reference = ReferenceParsing.parse(source)
        List<List<Integer>> depths = depthsFromTree(reference, source.readLines().size(), NO_CLOSING_FENCE)
        List<String> topLevel = []
        for (Node block = reference.firstChild; block != null; block = block.next) {
            topLevel.add(block.class.simpleName)
        }

        when:
        MarkdownDepthPreflight result = MarkdownDepthBound.of(source, SIBLING_LIMITS)

        then:
        verifyAll {
            topLevel == expectedBlocks
            depths.collect { it[0] }.max() == expectedPeak
            result == expected
        }

        where:
        source                     || expectedBlocks                                        | expectedPeak || expected
        ''                         || []                                                    | null         || WITHIN
        DIFFERENT_KIND_SIBLINGS    || ['BlockQuote', 'BulletList', 'BlockQuote', 'OrderedList'] | 1         || WITHIN
        '> a\n\n- > b\n\n> c\n\n1. d' || ['BlockQuote', 'BulletList', 'BlockQuote', 'OrderedList'] | 2    || NESTING_REFUSAL
    }

    def 'checks repeated quote lines at the source bound and refuses one extra quote level'() {
        given:
        int sourceBound = DEFAULT_LIMITS.maximumSourceCharacters()
        String line = '> '.repeat(quoteDepth - 1) + '>\n'
        String source = line.repeat(sourceBound.intdiv(line.length())) +
                ' '.repeat(sourceBound % line.length())
        assert source.length() == sourceBound

        when:
        MarkdownDepthPreflight result = MarkdownDepthBound.of(source, DEFAULT_LIMITS)

        then:
        result == expected

        where:
        quoteDepth       || expected
        CONTAINER_NESTING     || WITHIN
        CONTAINER_NESTING + 1 || NESTING_REFUSAL
    }

    def 'requests tree inspection only above the selected inline allowance'() {
        given:
        String source = prefix + '['.repeat(openers - 1) + '[leaf](/target)\n# Reset'

        when:
        MarkdownDepthPreflight result = MarkdownDepthBound.of(source, limitsFor(PARSER_BOUND))

        then:
        result == expected

        where:
        prefix | openers          || expected
        '# '   | PARSER_BOUND - 1 || WITHIN
        '# '   | PARSER_BOUND     || WITHIN
        '# '   | PARSER_BOUND + 1 || new MarkdownDepthPreflight.InspectInline()
        ''     | PARSER_BOUND - 1 || WITHIN
        ''     | PARSER_BOUND     || WITHIN
        ''     | PARSER_BOUND + 1 || new MarkdownDepthPreflight.InspectInline()
    }

    def 'matches simultaneous openers across continuations and resets for #scenario'() {
        given:
        List<String> lines = source.readLines()
        Node referenceTree = ReferenceParsing.parse(source)
        List<List<Integer>> reference = depthsFromTree(referenceTree, lines.size(), closingFenceLine)
        Set<String> kinds = nodeKinds(referenceTree)
        // Source spans omit trailing blank lines that can still have open container parsers.
        List<Integer> nonBlankLines = (0..<lines.size()).findAll { int line ->
            !(lines[line] ==~ /[ \t]*/)
        }

        when:
        List<List<Integer>> actual = preflightDepths(source, limits)

        then:
        verifyAll {
            kinds.containsAll(witnessKinds)
            actual.size() == lines.size()
            nonBlankLines.collect { actual[it] } == nonBlankLines.collect { reference[it] }
        }

        where:
        scenario                | source                                                               | limits           | closingFenceLine || witnessKinds
        'lazy continuation'     | '> - first\nlazy text\n# Reset\n'                                     | DEFAULT_LIMITS   | NO_CLOSING_FENCE || ['ListItem', 'Heading']
        'sibling list items'    | '- first\n\t> quoted\n- second\n# Reset'                              | DEFAULT_LIMITS   | NO_CLOSING_FENCE || ['ListItem', 'BlockQuote']
        'quote prefixes'        | '> > inside\r\n> # Outer\r# Reset'                                   | DEFAULT_LIMITS   | NO_CLOSING_FENCE || ['BlockQuote', 'Heading']
        'footnote continuation' | '[^a]: > First\n    > continued\n    # Footnote heading\n# Reset'     | DEFAULT_LIMITS   | NO_CLOSING_FENCE || ['FootnoteDefinition', 'BlockQuote']
        'closing code fence'    | '> ```\n> code\n> ```\n> # Heading\n# Reset'                          | DEFAULT_LIMITS   | 2                || ['FencedCodeBlock', 'Heading']
        'HTML ends at blank'    | '<div>\nbody\n\n# Reset'                                              | DEFAULT_LIMITS   | NO_CLOSING_FENCE || ['HtmlBlock', 'Heading']
        'table header'          | '> a|b\n> -|-\n> c|d\n# Reset'                                       | DEFAULT_LIMITS   | NO_CLOSING_FENCE || ['TableBlock', 'TableBody']
        'pipe-only line'        | 'a|b\n-|-\nc|d\n|\n# Reset'                                          | DEFAULT_LIMITS   | NO_CLOSING_FENCE || ['TableBlock', 'Paragraph']
        'lazy table row'        | '> a|b\n> -|-\nc|d\n# Reset'                                         | DEFAULT_LIMITS   | NO_CLOSING_FENCE || ['BlockQuote', 'TableBlock', 'TableBody']
        'Setext heading'        | '> Title\n> ===\n# Reset'                                             | DEFAULT_LIMITS   | NO_CLOSING_FENCE || ['BlockQuote', 'Heading']
        'link definition'       | '> [ref]: /target\n> [ref]\n# Reset'                                  | DEFAULT_LIMITS   | NO_CLOSING_FENCE || ['LinkReferenceDefinition', 'Link']
        'indented paragraph'    | '> paragraph\n>     continued\n# Reset'                              | DEFAULT_LIMITS   | NO_CLOSING_FENCE || ['Paragraph', 'Heading']
        'different siblings'    | DIFFERENT_KIND_SIBLINGS                                              | SIBLING_LIMITS  | NO_CLOSING_FENCE || ['BlockQuote', 'BulletList', 'OrderedList']
        'many sibling items'    | siblingItems()                                                       | SIBLING_LIMITS  | NO_CLOSING_FENCE || ['BulletList', 'ListItem', 'Heading']
        'tab and delimiters'    | tabIndentedDelimiters()                                               | SIBLING_LIMITS  | NO_CLOSING_FENCE || ['ListItem', 'Emphasis', 'Strikethrough', 'Link', 'Image']
    }

    def 'applies blank-line continuation rules for #scenario'() {
        expect:
        preflightDepths(source, SIBLING_LIMITS) == expectedDepths

        where:
        scenario                       | source                   || expectedDepths
        '5.1 blank closes block quote'  | '> a\n\n# Reset'         || [[1, 0, 3], [0, 0, 1], [0, 0, 2]]
        '5.2 blank keeps bullet item'   | '- b\n\n# Reset'         || [[1, 1, 4], [1, 1, 3], [0, 0, 2]]
        '5.2 blank keeps ordered item'  | '1. d\n \t\n# Reset'     || [[1, 1, 4], [1, 1, 3], [0, 0, 2]]
        '4.6 blank closes type 6 HTML'  | '<div>\nbody\n\n# Reset' || [[0, 0, 2], [0, 0, 2], [0, 0, 1], [0, 0, 2]]
    }

    def 'counts an admitted list and heading below the parser cap as the tree does'() {
        given:
        String source = footnotePrefix(PARSER_BOUND - 5) + '- # Heading'
        Node reference = ReferenceParsing.parse(source)
        List<List<Integer>> depths = depthsFromTree(reference, 1, NO_CLOSING_FENCE)

        when:
        List<List<Integer>> actual = preflightDepths(source, DEFAULT_LIMITS)

        then:
        verifyAll {
            nodeKinds(reference).containsAll(['FootnoteDefinition', 'BulletList', 'ListItem', 'Heading'])
            actual == depths
            actual == [[1, 1, PARSER_BOUND - 1]]
        }
    }

    def 'counts both list parsers started at the default cap and refuses the fallback paragraph'() {
        given:
        int definitions = DEFAULT_BLOCK_PARSER_CAP - DOCUMENT_PARSERS
        String source = footnotePrefix(definitions) + '- # Heading'
        def bound = new MarkdownDepthBound(source, DEFAULT_LIMITS)
        // Past the parser cap the heading factory is skipped and the remaining text opens a paragraph.
        long expectedParsers = definitions + LIST_START_PARSERS + PARAGRAPH_PARSERS

        when:
        boolean accepted = bound.advanceLine()

        then:
        verifyAll {
            !accepted
            bound.containerNesting() == 1
            bound.listDepth() == 1
            bound.nonRootFrames() == expectedParsers
        }
    }

    def 'advances past a CRLF pair without consuming the first unit of the next line'() {
        given:
        int length = source.length()

        when:
        int next = MarkdownDepthBound.afterLine(source, ending, length)

        then:
        next == expected

        where:
        source   | ending || expected
        'a'      | 1      || 1
        'a\r'    | 1      || 2
        'a\rb'   | 1      || 2
        'a\nb'   | 1      || 2
        'a\r\nb' | 1      || 3
    }

    def 'keeps delimited HTML and indented code open across blank lines and releases them for the next block'() {
        given:
        Node block = ReferenceParsing.parse(source).firstChild

        when:
        List<List<Integer>> actual = preflightDepths(source, DEFAULT_LIMITS)

        then:
        verifyAll {
            actual == [[0, 0, 2], [0, 0, 2], [0, 0, 2], [0, 0, 2]]
            block.class.simpleName == firstKind
            block.literal.readLines().collect { it.trim() } == literalLines
            block.next.class.simpleName == 'Heading'
            block.next.next == null
        }

        where:
        source                            || firstKind           | literalLines
        '<!-- start\n \n-->\n# Reset'      || 'HtmlBlock'         | ['<!-- start', '', '-->']
        '    alpha\n    beta\n\n# Reset'  || 'IndentedCodeBlock' | ['alpha', 'beta']
    }

    def 'committing a multiline reference clears the pending paragraph before the next block'() {
        given:
        String source = '[ref\nlabel]: /target\n---'
        Node reference = ReferenceParsing.parse(source)
        Node definition = reference.firstChild

        when:
        List<List<Integer>> actual = preflightDepths(source, DEFAULT_LIMITS)

        then:
        verifyAll {
            definition.class.simpleName == 'LinkReferenceDefinition'
            definition.destination == '/target'
            definition.next.class.simpleName == 'ThematicBreak'
            definition.next.next == null
            actual == depthsFromTree(reference, source.readLines().size(), NO_CLOSING_FENCE)
        }
    }

    def 'a depth preflight refusal rejects a reason that belongs to another budget'() {
        when:
        new MarkdownDepthPreflight.Refused(MarkdownRefusal.SOURCE_LIMIT)

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Invalid depth preflight refusal reason'
    }

    private static MarkdownLimits limitsFor(int depth) {
        MarkdownLimits.builder().maximumNesting(depth).build()
    }

    private static String siblingItems() {
        return (1..SIBLING_ITEM_COUNT).collect { "- item $it" }.join('\n') + '\n# Reset'
    }

    private static String tabIndentedDelimiters() {
        return '-\t*first* ~~gone~~ [link](/target) ![image](/image.png)\n' +
                '\t*continued* ~more~ [other](/target) ![alt](/image.png)\n# Reset'
    }

    private static String footnotePrefix(int definitions) {
        return (1..definitions).collect { "[^${it}]: " }.join('')
    }

    private static List<List<Integer>> preflightDepths(String source, MarkdownLimits limits) {
        def bound = new MarkdownDepthBound(source, limits)
        List<List<Integer>> depths = []
        while (bound.hasLine()) {
            bound.advanceLine()
            int openParsers = Math.toIntExact(bound.nonRootFrames() + DOCUMENT_PARSERS)
            depths.add([bound.containerNesting(), bound.listDepth(), openParsers])
        }
        return depths
    }

    private static final class BlockSpanFrame {
        final Node node
        final int container
        final int lists
        final int openParsers

        BlockSpanFrame(Node node, int container, int lists, int openParsers) {
            this.node = node
            this.container = container
            this.lists = lists
            this.openParsers = openParsers
        }
    }

    private static List<List<Integer>> depthsFromTree(Node root, int lineCount, int closingFenceLine) {
        List<List<Integer>> depths = (0..<lineCount).collect { [0, 0, DOCUMENT_PARSERS] }
        Deque<BlockSpanFrame> pending = new ArrayDeque<>()
        if (root.firstChild != null) {
            pending.push(new BlockSpanFrame(root.firstChild, 0, 0, DOCUMENT_PARSERS))
        }

        while (!pending.isEmpty()) {
            BlockSpanFrame frame = pending.pop()
            Node node = frame.node
            if (node.next != null) {
                pending.push(new BlockSpanFrame(node.next, frame.container, frame.lists, frame.openParsers))
            }
            if (!(node instanceof Block)) {
                continue
            }

            int container = frame.container + (node instanceof BlockQuote || node instanceof ListBlock ? 1 : 0)
            int lists = frame.lists + (node instanceof ListBlock ? 1 : 0)
            int openParsers = frame.openParsers + 1

            // A definition span stands in for the paragraph parser that collected it.
            for (SourceSpan span : node.sourceSpans) {
                int line = span.lineIndex
                // The closing fence is part of the code block span and closes its parser on that line.
                int openAfterLine = node instanceof FencedCodeBlock && line == closingFenceLine
                        ? frame.openParsers
                        : openParsers
                if (openAfterLine >= depths[line][2]) {
                    depths[line] = [container, lists, openAfterLine]
                }
            }

            // The table parser builds its row and cell nodes inside a single block parser.
            if (!(node instanceof TableBlock) && node.firstChild != null) {
                pending.push(new BlockSpanFrame(node.firstChild, container, lists, openParsers))
            }
        }
        return depths
    }

    private static Set<String> nodeKinds(Node root) {
        Set<String> kinds = [] as Set
        Deque<Node> pending = new ArrayDeque<>()
        pending.push(root)
        while (!pending.isEmpty()) {
            Node node = pending.pop()
            kinds.add(node.class.simpleName)
            for (Node child = node.firstChild; child != null; child = child.next) {
                pending.push(child)
            }
        }
        return kinds
    }
}
