package org.libprunus.document.markdown

import java.util.concurrent.atomic.AtomicInteger
import org.commonmark.ext.footnotes.FootnoteReference
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.node.Heading
import org.commonmark.node.Link
import org.commonmark.node.Node
import org.commonmark.node.Paragraph
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.parser.Parser
import org.libprunus.document.markdown.fixture.CancellationAt
import org.libprunus.document.markdown.fixture.NestedShape
import org.libprunus.document.markdown.fixture.RecordingMemberWork
import org.libprunus.document.markdown.fixture.ReferenceParsing
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import spock.lang.Specification

class MarkdownParsingSpec extends Specification {
    private static final MarkdownLimits DEFAULT_LIMITS = MarkdownLimits.builder().build()
    private static final String TABLE = 'a|b\n-|- \nc|d'
    private static final long TABLE_BOUND = MarkdownTableBound.of(TABLE, Long.MAX_VALUE)
    private static final String FOOTNOTES =
            'a[^a] b[^b]\n\n[^a]: First.\n\n[^b]: Second.'
    private static final int PARSER_ENTRY_CHECK = 2
    private static final String DEPTH_BOUND_SOURCE =
            NestedShape.QUOTES.markdown(MarkdownLimits.NESTING + 1)
    private static final List<String> ONE_COLUMN_HEADER = ['a']
    private static final String ONE_COLUMN_HEADER_LINE = '| ' + ONE_COLUMN_HEADER.join(' | ') + ' |'
    private static final String ONE_COLUMN_SEPARATOR = '| - |'
    private static final String EMPTY_CELL_ROW = '| |'

    private enum SourceScenario {
        TABLE,
        SINGLE_TILDE,
        AUTOLINK,
        TASK_ITEM,
        FOOTNOTE,
        SINGLE_LEADING_BOM,
        DOUBLE_LEADING_BOM,
        STRONG_EMPHASIS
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

    private static List<List<List<Integer>>> blockSpans(Node root) {
        List<List<List<Integer>>> blocks = []
        for (Node block = root.firstChild; block != null; block = block.next) {
            blocks.add(spans(block))
        }
        blocks
    }

    private static List<List<Integer>> spans(Node node) {
        node.sourceSpans.collect { [it.lineIndex, it.columnIndex, it.inputIndex, it.length] }
    }

    private static String tableWithCells(int cells) {
        int columns = ONE_COLUMN_HEADER.size()
        int bodyRows = cells - columns
        [ONE_COLUMN_HEADER_LINE, ONE_COLUMN_SEPARATOR].join('\n') +
                (('\n' + EMPTY_CELL_ROW) * bodyRows)
    }

    def 'parses #scenario and preserves block source spans'() {
        given:
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        MarkdownParse.Parsed parsed = result as MarkdownParse.Parsed
        Node root = parsed.tree().root()
        verifyAll {
            descendants(root).any { it.class == expectedKind }
            blockSpans(root) == expectedBlockSpans
            def lastSpan = root.lastChild.sourceSpans.last()
            lastSpan.inputIndex + lastSpan.length == parsed.tree().source().length()
        }

        where:
        scenario                          | source                  || expectedKind       | expectedBlockSpans
        SourceScenario.TABLE              | 'a|b\n-|- \nc|d'        || TableBlock         | [[[0, 0, 0, 3], [1, 0, 4, 4], [2, 0, 9, 3]]]
        SourceScenario.SINGLE_TILDE       | '~gone~'                || Strikethrough      | [[[0, 0, 0, 6]]]
        SourceScenario.AUTOLINK           | 'www.example.org'       || Link               | [[[0, 0, 0, 15]]]
        SourceScenario.TASK_ITEM          | '- [x] done'            || TaskListItemMarker | [[[0, 0, 0, 10]]]
        SourceScenario.FOOTNOTE           | 'x[^a]\n\n[^a]: note'   || FootnoteReference  | [[[0, 0, 0, 5]], [[2, 0, 7, 10]]]
        SourceScenario.SINGLE_LEADING_BOM | '\uFEFF# Heading'       || Heading            | [[[0, 0, 0, 9]]]
        SourceScenario.DOUBLE_LEADING_BOM | '\uFEFF\uFEFF# Heading' || Paragraph          | [[[0, 0, 0, 10]]]
        SourceScenario.STRONG_EMPHASIS    | '**bold**'              || StrongEmphasis     | [[[0, 0, 0, 8]]]
    }

    def 'keeps the second leading byte order mark as paragraph text'() {
        given:
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })

        when:
        MarkdownParse result = MarkdownParsing.parse('\uFEFF\uFEFF# Heading', budget)

        then:
        MarkdownParse.Parsed parsed = result as MarkdownParse.Parsed
        Node paragraph = parsed.tree().root().firstChild
        verifyAll {
            paragraph.class.simpleName == 'Paragraph'
            paragraph.firstChild instanceof Text
            paragraph.firstChild.literal == '\uFEFF# Heading'
            paragraph.next == null
        }
    }

    def 'preserves source spans on both block and inline text'() {
        given:
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })

        when:
        MarkdownParse result = MarkdownParsing.parse('**bold**', budget)

        then:
        MarkdownParse.Parsed parsed = result as MarkdownParse.Parsed
        Node paragraph = parsed.tree().root().firstChild
        List<Text> textNodes = descendants(paragraph).findAll { it instanceof Text }
        verifyAll {
            spans(paragraph) == [[0, 0, 0, 8]]
            textNodes.size() == 1
            textNodes[0].literal == 'bold'
            spans(textNodes[0]) == [[0, 2, 2, 4]]
        }
    }

    def 'refuses source length before depth when the source allowance is one character short'() {
        given:
        String source = DEPTH_BOUND_SOURCE
        MarkdownLimits limits = MarkdownLimits.builder()
                .maximumSourceCharacters(source.length() - 1)
                .build()
        RecordingMemberWork work = new RecordingMemberWork()
        MarkdownBudget budget = MarkdownBudget.create(limits, { false })
        budget.memberWork(work)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.SOURCE_LIMIT)
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == 0
            work.total(MarkdownBudget.Work.TABLE_CELLS) == 0
            budget.retainedSourceCharacters() == 0
        }
    }

    def 'refuses the same deep source for nesting once its length fits exactly'() {
        given:
        String source = DEPTH_BOUND_SOURCE
        MarkdownLimits limits = MarkdownLimits.builder()
                .maximumSourceCharacters(source.length())
                .build()
        RecordingMemberWork work = new RecordingMemberWork()
        MarkdownBudget budget = MarkdownBudget.create(limits, { false })
        budget.memberWork(work)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.NESTING_LIMIT)
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == source.length()
            work.total(MarkdownBudget.Work.TABLE_CELLS) == 0
            budget.retainedSourceCharacters() == 0
        }
    }

    def 'cancellation after CommonMark returns stops before the syntax tree scan'() {
        given:
        MarkdownLimits limits = MarkdownLimits.builder().maximumTableCells(TABLE_BOUND).build()
        boolean parserFinished = false
        MarkdownBudget budget = MarkdownBudget.create(limits, {
            parserFinished && !StackWalker.getInstance().walk { frames ->
                frames.anyMatch { it.className == MarkdownScan.name }
            }
        })
        budget.@configuredParser = Parser.builder()
                .extensions([TablesExtension.builder().maxCells((int) TABLE_BOUND).build()])
                .postProcessor { root ->
                    parserFinished = true
                    root
                }
                .build()

        when:
        MarkdownParse result = MarkdownParsing.parse(TABLE, budget)

        then:
        verifyAll {
            parserFinished
            result == new MarkdownParse.Refused(MarkdownRefusal.CANCELLED)
            budget.remainingTableCells() == 0
            budget.retainedSourceCharacters() == 0
        }
    }

    def 'cancellation at #stage preserves spent work and retains no parsed unit'() {
        given:
        RecordingMemberWork work = new RecordingMemberWork()
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, stage.signal(work))
        budget.memberWork(work)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.CANCELLED)
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == expectedSource
            work.total(MarkdownBudget.Work.TABLE_CELLS) == expectedTableCells
            budget.retainedSourceCharacters() == 0
        }

        where:
        stage                            | source    || expectedSource     | expectedTableCells
        CancellationAt.SOURCE_ADMISSION  | TABLE     || 0                  | 0
        CancellationAt.COMMONMARK_PARSE  | TABLE     || TABLE.length()     | TABLE_BOUND
        CancellationAt.SYNTAX_TREE       | TABLE     || TABLE.length()     | TABLE_BOUND
        CancellationAt.FOOTNOTE_REFERENCES | FOOTNOTES || FOOTNOTES.length() | 0
    }

    def 'a completed parse returns its full tree when cancellation stays false'() {
        given:
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })

        when:
        MarkdownParse result = MarkdownParsing.parse('# Heading\n\nBody.', budget)

        then:
        MarkdownParse.Parsed parsed = result as MarkdownParse.Parsed
        verifyAll {
            parsed.tree().root().firstChild.class.simpleName == 'Heading'
            parsed.tree().root().firstChild.next.class.simpleName == 'Paragraph'
            parsed.tree().root().firstChild.next.next == null
        }
    }

    def 'refuses an unaffordable table bound before parsing'() {
        given:
        MarkdownLimits limits = MarkdownLimits.builder().maximumTableCells(TABLE_BOUND - 1).build()
        AtomicInteger checks = new AtomicInteger()
        RecordingMemberWork work = new RecordingMemberWork()
        MarkdownBudget budget = MarkdownBudget.create(limits, { checks.incrementAndGet() >= PARSER_ENTRY_CHECK })
        budget.memberWork(work)

        when:
        MarkdownParse result = MarkdownParsing.parse(TABLE, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.TABLE_LIMIT)
            checks.get() == 1
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == TABLE.length()
            work.total(MarkdownBudget.Work.TABLE_CELLS) == 0
            budget.retainedSourceCharacters() == 0
        }
    }

    def 'refuses a table above the fixed cell limit before parsing'() {
        given:
        int columns = (int) Math.ceil(Math.sqrt(MarkdownLimits.TABLE_CELLS))
        int bodyRows = MarkdownLimits.TABLE_CELLS.intdiv(columns)
        String source = ('a|' * columns) + '\n' + ('-|' * columns) + ('\nx|' * bodyRows)
        assert (bodyRows + 1L) * columns > MarkdownLimits.TABLE_CELLS
        assert source.length() <= DEFAULT_LIMITS.maximumSourceCharacters()
        AtomicInteger checks = new AtomicInteger()
        RecordingMemberWork work = new RecordingMemberWork()
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { checks.incrementAndGet() >= PARSER_ENTRY_CHECK })
        budget.memberWork(work)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        noExceptionThrown()
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.TABLE_LIMIT)
            checks.get() == 1
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == source.length()
            work.total(MarkdownBudget.Work.TABLE_CELLS) == 0
            budget.retainedSourceCharacters() == 0
        }
    }

    def 'the stock parser returns a complete table at its per-table cell limit'() {
        given:
        String source = tableWithCells(MarkdownLimits.TABLE_CELLS)

        when:
        def root = ReferenceParsing.parse(source)

        then:
        def table = root.firstChild
        def head = table.firstChild
        def body = head.next
        long bodyRows = 0
        boolean bodyHasOnlyEmptySingleCellRows = true
        for (def row = body.firstChild; row != null; row = row.next) {
            bodyRows++
            def cell = row.firstChild
            bodyHasOnlyEmptySingleCellRows &= row.class.simpleName == 'TableRow' &&
                    cell?.class?.simpleName == 'TableCell' && cell.next == null && cell.firstChild == null
        }
        verifyAll {
            root.class.simpleName == 'Document'
            table.class.simpleName == 'TableBlock'
            table.next == null
            head.class.simpleName == 'TableHead'
            head.firstChild.firstChild.firstChild.literal == ONE_COLUMN_HEADER.first()
            head.firstChild.firstChild.next == null
            head.firstChild.next == null
            body.class.simpleName == 'TableBody'
            bodyRows == MarkdownLimits.TABLE_CELLS - ONE_COLUMN_HEADER.size()
            bodyHasOnlyEmptySingleCellRows
            body.next == null
        }
    }

    def 'the stock parser refuses a table one cell above its per-table limit'() {
        given:
        String source = tableWithCells(MarkdownLimits.TABLE_CELLS + 1)
        Node root = null

        when:
        root = ReferenceParsing.parse(source)

        then:
        thrown(IllegalArgumentException)
        root == null
    }
}
