package org.libprunus.document.markdown

import java.util.concurrent.atomic.AtomicInteger
import org.commonmark.ext.footnotes.FootnoteDefinition
import org.commonmark.node.Link
import org.commonmark.node.ListBlock
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.Paragraph
import org.commonmark.node.Text
import org.libprunus.document.markdown.fixture.NestedShape
import org.libprunus.document.markdown.fixture.RecordingMemberWork
import org.libprunus.document.markdown.fixture.ReferenceParsing
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal

import spock.lang.Specification

class MarkdownParsingDepthIntegrationSpec extends Specification {
    private static final MarkdownLimits DEFAULT_LIMITS = MarkdownLimits.builder().build()
    private static final String TABLE = 'a|b\n-|- \nc|d'
    private static final long TABLE_BOUND = MarkdownTableBound.of(TABLE, Long.MAX_VALUE)
    private static final int TIGHTENED_CONTAINER_NESTING = 3
    private static final int INLINE_BOUND = MarkdownLimits.PARSER_NESTING
    private static final int PARSER_ENTRY_CHECK = 2
    private static final int SIBLING_ITEM_COUNT = 260
    private static final String EXCESS_CONTAINER_NESTING_SOURCE =
            NestedShape.QUOTES.markdown(MarkdownLimits.NESTING + 1)

    private static final class ListDepthFrame {
        final Node node
        final int ancestorListDepth

        ListDepthFrame(Node node, int ancestorListDepth) {
            this.node = node
            this.ancestorListDepth = ancestorListDepth
        }
    }

    private static List<Node> descendants(Node root) {
        List<Node> found = []
        Deque<Node> pending = new ArrayDeque<>()
        pending.push(root)
        while (!pending.isEmpty()) {
            Node node = pending.pop()
            found.add(node)
            for (Node child = node.lastChild; child != null; child = child.previous) {
                pending.push(child)
            }
        }
        return found
    }

    private static int deepestListDepth(Node root) {
        int deepest = 0
        Deque<ListDepthFrame> pending = new ArrayDeque<>()
        pending.push(new ListDepthFrame(root, 0))
        while (!pending.isEmpty()) {
            ListDepthFrame frame = pending.pop()
            Node node = frame.node
            int depth = frame.ancestorListDepth + (node instanceof ListBlock ? 1 : 0)
            deepest = Math.max(deepest, depth)
            for (Node child = node.lastChild; child != null; child = child.previous) {
                pending.push(new ListDepthFrame(child, depth))
            }
        }
        return deepest
    }

    private static String nestedBulletList(int levels) {
        return (0..<levels).collect { level ->
            ('  ' * level) + "- item ${level + 1}"
        }.join('\n')
    }

    private static String inlineLinkAfterOpeners(int openers) {
        return '['.repeat(openers - 1) + '[leaf](/target)'
    }

    def 'ordinary parsing retains all nested lists beyond the Word numbering limit'() {
        given:
        int expectedLevels = MarkdownLimits.LIST_DEPTH + 1
        String source = nestedBulletList(expectedLevels)
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        MarkdownParse.Parsed parsed = result as MarkdownParse.Parsed
        Node root = parsed.tree().root()
        List<Node> nodes = descendants(root)
        verifyAll {
            parsed.tree().shape() == MarkdownShape.BLOCK
            root.firstChild instanceof ListBlock
            root.firstChild.next == null
            nodes.count { it instanceof ListBlock } == expectedLevels
            nodes.count { it instanceof ListItem } == expectedLevels
            deepestListDepth(root) == expectedLevels
            nodes.findAll { it instanceof Text }*.literal ==
                    (1..expectedLevels).collect { "item $it" }
        }
    }

    def 'a list past the container nesting limit is refused instead of becoming plain text'() {
        given:
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })
        String source = nestedBulletList(DEFAULT_LIMITS.maximumNesting() + 1)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        result == new MarkdownParse.Refused(MarkdownRefusal.NESTING_LIMIT)
    }

    def 'retains every sibling in a long list at a nesting allowance of one'() {
        given:
        String source = (1..SIBLING_ITEM_COUNT).collect { "- item $it" }.join('\n')
        MarkdownLimits limits = MarkdownLimits.builder().maximumNesting(1).build()
        MarkdownBudget budget = MarkdownBudget.create(limits, { false })

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        Node root = (result as MarkdownParse.Parsed).tree().root()
        List<Node> nodes = descendants(root)
        verifyAll {
            nodes.count { it instanceof ListBlock } == 1
            nodes.count { it instanceof ListItem } == SIBLING_ITEM_COUNT
            nodes.findAll { it instanceof Text }*.literal == (1..SIBLING_ITEM_COUNT).collect { "item $it" }
        }
    }

    def 'preserves every footnote definition one open block parser below the default cap'() {
        given:
        int definitions = MarkdownLimits.PARSER_NESTING - 3
        String source = NestedShape.footnoteDefinitions(definitions)
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        Node block = (result as MarkdownParse.Parsed).tree().root().firstChild
        List<String> labels = []
        while (block instanceof FootnoteDefinition) {
            labels.add(block.label)
            block = block.firstChild
        }
        verifyAll {
            labels == (1..definitions).collect { it.toString() }
            block instanceof Paragraph
            block?.firstChild?.literal == 'leaf'
        }
    }

    def 'parses every nested shape at its exact container nesting limit and retains its blocks'() {
        given:
        String source = shape.markdown(limit)
        MarkdownLimits limits = MarkdownLimits.builder().maximumNesting(limit).build()
        MarkdownBudget budget = MarkdownBudget.create(limits, { false })

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        Node root = (result as MarkdownParse.Parsed).tree().root()
        List<Node> nodes = descendants(root)
        verifyAll {
            nodes.count { it.class.simpleName == 'BlockQuote' || it instanceof ListBlock } == limit
            nodes.findAll { it instanceof Text }*.literal.contains('item0')
            budget.retainedSourceCharacters() == source.length()
        }

        where:
        [shape, limit] << [NestedShape.values().toList(), [1, 2, 3]].combinations()
    }

    def 'refuses every nested shape one level past its container nesting limit before parsing'() {
        given:
        String source = shape.markdown(limit + 1)
        MarkdownLimits limits = MarkdownLimits.builder().maximumNesting(limit).build()
        AtomicInteger checks = new AtomicInteger()
        RecordingMemberWork work = new RecordingMemberWork()
        MarkdownBudget budget = MarkdownBudget.create(limits, { checks.incrementAndGet() >= PARSER_ENTRY_CHECK })
        budget.memberWork(work)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.NESTING_LIMIT)
            checks.get() == 1
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == source.length()
            work.total(MarkdownBudget.Work.TABLE_CELLS) == 0
            budget.retainedSourceCharacters() == 0
        }

        where:
        [shape, limit] << [NestedShape.values().toList(), [1, 2, 3]].combinations()
    }

    def 'refuses the governing table or depth limit before parsing for #scenario'() {
        given:
        String source = TABLE + '\n\n' + deepSource
        AtomicInteger checks = new AtomicInteger()
        RecordingMemberWork work = new RecordingMemberWork()
        MarkdownBudget budget = MarkdownBudget.create(
                limits, { checks.incrementAndGet() >= PARSER_ENTRY_CHECK })
        budget.memberWork(work)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(reason)
            checks.get() == 1
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == source.length()
            work.total(MarkdownBudget.Work.TABLE_CELLS) == 0
            budget.retainedSourceCharacters() == 0
        }

        where:
        scenario                      | deepSource                                                         | limits || reason
        'default container nesting'   | EXCESS_CONTAINER_NESTING_SOURCE                                    | DEFAULT_LIMITS || MarkdownRefusal.NESTING_LIMIT
        'tightened container nesting' | NestedShape.QUOTES.markdown(TIGHTENED_CONTAINER_NESTING + 1)       | MarkdownLimits.builder().maximumNesting(TIGHTENED_CONTAINER_NESTING).build() || MarkdownRefusal.NESTING_LIMIT
        'open block parsers'          | NestedShape.footnoteDefinitions(MarkdownLimits.PARSER_NESTING - 2) | DEFAULT_LIMITS || MarkdownRefusal.NESTING_LIMIT
        'depth and table fail'        | EXCESS_CONTAINER_NESTING_SOURCE                                    | MarkdownLimits.builder().maximumTableCells(TABLE_BOUND - 1).build() || MarkdownRefusal.TABLE_LIMIT
    }

    def 'quotes and lists beside each other each start at the top level in block preflight'() {
        given:
        MarkdownLimits limits = MarkdownLimits.builder().maximumNesting(1).build()
        MarkdownBudget budget = MarkdownBudget.create(limits, { false })

        when:
        MarkdownParse result = MarkdownParsing.parse('> a\n\n- b\n\n> c\n\n1. d', budget)

        then:
        MarkdownParse.Parsed parsed = result as MarkdownParse.Parsed
        List<String> blockKinds = []
        for (Node block = parsed.tree().root().firstChild; block != null; block = block.next) {
            blockKinds.add(block.class.simpleName)
        }
        blockKinds == ['BlockQuote', 'BulletList', 'BlockQuote', 'OrderedList']
    }

    def 'refuses excess block nesting before parsing for #scenario'() {
        given:
        MarkdownLimits limits = MarkdownLimits.builder().maximumNesting(1).build()
        AtomicInteger checks = new AtomicInteger()
        RecordingMemberWork work = new RecordingMemberWork()
        MarkdownBudget budget = MarkdownBudget.create(limits, { checks.incrementAndGet() >= PARSER_ENTRY_CHECK })
        budget.memberWork(work)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.NESTING_LIMIT)
            checks.get() == 1
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == source.length()
            work.total(MarkdownBudget.Work.TABLE_CELLS) == 0
            budget.retainedSourceCharacters() == 0
        }

        where:
        scenario               | source
        'nested quotes'        | '> > x'
        'blocks in a footnote' | 'a[^1]\n\n[^1]: > - deep'
    }

    def 'refuses excess inline depth during scanning without retaining a tree for #scenario'() {
        given:
        int depth = limits.maximumNesting() + 1
        String source = '!['.repeat(depth) + 'leaf' + '](/target)'.repeat(depth)
        RecordingMemberWork work = new RecordingMemberWork()
        MarkdownBudget budget = MarkdownBudget.create(limits, { false })
        budget.memberWork(work)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            MarkdownDepthBound.of(source, limits) == new MarkdownDepthPreflight.InspectInline()
            result == new MarkdownParse.Refused(MarkdownRefusal.NESTING_LIMIT)
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == source.length()
            work.total(MarkdownBudget.Work.TABLE_CELLS) == 0
            budget.retainedSourceCharacters() == 0
        }

        where:
        scenario                      | limits
        'default container nesting'   | DEFAULT_LIMITS
        'tightened container nesting' | MarkdownLimits.builder().maximumNesting(TIGHTENED_CONTAINER_NESTING).build()
    }

    def 'parses and retains a mixed quote and list at the exact container depth allowed by preflight'() {
        given:
        String source = '> - > leaf'
        MarkdownLimits limits = MarkdownLimits.builder().maximumNesting(TIGHTENED_CONTAINER_NESTING).build()
        RecordingMemberWork work = new RecordingMemberWork()
        MarkdownBudget budget = MarkdownBudget.create(limits, { false })
        budget.memberWork(work)
        Node referenceRoot = ReferenceParsing.parse(source)
        List<String> referenceKinds = descendants(referenceRoot).collect { it.class.simpleName }

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        MarkdownParse.Parsed parsed = result as MarkdownParse.Parsed
        List<Node> nodes = descendants(parsed.tree().root())
        verifyAll {
            referenceKinds == ['Document', 'BlockQuote', 'BulletList', 'ListItem', 'BlockQuote', 'Paragraph', 'Text']
            nodes.collect { it.class.simpleName } == referenceKinds
            nodes.findAll { it instanceof Text }*.literal == ['leaf']
            work.total(MarkdownBudget.Work.TABLE_CELLS) == 0
            budget.retainedSourceCharacters() == source.length()
        }
    }

    def 'preserves literal brackets and the final link at the inline parser cap'() {
        given:
        int openers = INLINE_BOUND
        String source = inlineLinkAfterOpeners(openers)
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        Node paragraph = (result as MarkdownParse.Parsed).tree().root().firstChild
        List<Node> nodes = descendants(paragraph)
        List<Link> links = nodes.findAll { it instanceof Link }
        verifyAll {
            paragraph.next == null
            nodes.findAll { it instanceof Text }*.literal.join('') ==
                    '['.repeat(openers - 1) + 'leaf'
            links.size() == 1
            links[0].destination == '/target'
            links[0].firstChild.literal == 'leaf'
            links[0].next == null
        }
    }

    def 'excess opener estimates reach cancellation at parser entry after charging the table'() {
        given:
        String source = TABLE + '\n\n' + inlineLinkAfterOpeners(openers)
        AtomicInteger checks = new AtomicInteger()
        RecordingMemberWork work = new RecordingMemberWork()
        MarkdownBudget budget = MarkdownBudget.create(
                DEFAULT_LIMITS, { checks.incrementAndGet() >= PARSER_ENTRY_CHECK })
        budget.memberWork(work)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.CANCELLED)
            checks.get() == PARSER_ENTRY_CHECK
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == source.length()
            work.total(MarkdownBudget.Work.TABLE_CELLS) == TABLE_BOUND
            budget.retainedSourceCharacters() == 0
        }

        where:
        openers << [INLINE_BOUND + 1, INLINE_BOUND + 2]
    }
}
