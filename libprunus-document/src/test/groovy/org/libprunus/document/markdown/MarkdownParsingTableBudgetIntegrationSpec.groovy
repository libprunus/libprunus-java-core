package org.libprunus.document.markdown

import ch.qos.logback.classic.Level
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableBody
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.Node
import org.commonmark.node.Paragraph
import org.commonmark.parser.Parser
import org.libprunus.document.markdown.fixture.RecordingMemberWork
import org.libprunus.document.markdown.fixture.RefusalLog
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import spock.lang.ResourceLock
import spock.lang.Specification

class MarkdownParsingTableBudgetIntegrationSpec extends Specification {
    private static final int COLUMNS = 481
    private static final int BODY_ROWS = 544
    private static final int PADDED_CELLS = COLUMNS * (BODY_ROWS + 1)
    private static final long PREFLIGHT_CELLS = COLUMNS * (BODY_ROWS + 2L)
    private static final long PADDED_TABLE_NODES = 5L + BODY_ROWS + PADDED_CELLS + COLUMNS + 2L * BODY_ROWS
    private static final String LARGE_TABLE = ('a|' * (COLUMNS - 1)) + 'a\n' +
            ('-|' * (COLUMNS - 1)) + '-' + ('\nx|y' * BODY_ROWS)
    private static final String SMALL_TABLE = 'a|b\n-|-\nx|y'
    private static final long SMALL_BOUND = 6L
    private static final int PIPE_HEAVY_LINES = 300
    private static final int PARAGRAPH_PIPES = 900

    def 'a pipe-heavy paragraph without a delimiter row is admitted under the defaults'() {
        given:
        String firstLine = 'text' + '|'.repeat(PARAGRAPH_PIPES)
        String source = firstLine + '\nmore'.repeat(PIPE_HEAVY_LINES - 1)
        MarkdownBudget budget = budgetFor(MarkdownLimits.builder())
        assert (PARAGRAPH_PIPES + 1L) * PIPE_HEAVY_LINES > MarkdownLimits.TABLE_CELLS

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        MarkdownTree tree = parsedTree(result)
        verifyAll {
            tree.root().firstChild instanceof Paragraph
            tree.root().firstChild.firstChild.literal == firstLine
            tree.root().firstChild.next == null
            tree.tableCellBound() == 0
            budget.remainingTableCells() == MarkdownLimits.TABLE_CELLS
        }
    }

    @ResourceLock('org.libprunus.document')
    def 'the preflight refuses a table at the parser cell cap without entering the parser'() {
        given:
        int side = (int) Math.sqrt(MarkdownLimits.TABLE_CELLS)
        int bodyRows = side - 1
        String source = ('a|' * side) + '\n' + ('-|' * side) + ('\nx|' * bodyRows)
        MarkdownBudget budget = budgetFor(MarkdownLimits.builder().maximumNodes(Long.MAX_VALUE))
        RefusalLog log = new RefusalLog()
        assert side * (bodyRows + 1) == MarkdownLimits.TABLE_CELLS

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.TABLE_LIMIT)
            budget.remainingTableCells() == MarkdownLimits.TABLE_CELLS
            budget.retainedSourceCharacters() == 0
            log.events() == [[MarkdownRefusal.name, Level.DEBUG, 'Markdown refused: rule=TABLE_LIMIT stage=TABLE_PREFLIGHT', null]]
        }

        cleanup:
        log?.close()
    }

    def 'the oversized fixture has one cell over the default after CommonMark pads the short rows'() {
        given:
        Parser reference = Parser.builder()
                .extensions([TablesExtension.builder().maxCells(PADDED_CELLS).build()])
                .build()

        when:
        Node root = reference.parse(LARGE_TABLE)

        then:
        Map shape = tableShape(root)
        verifyAll {
            shape == expectedShape()
            shape.cells == MarkdownLimits.TABLE_CELLS + 1
            LARGE_TABLE.length() < MarkdownLimits.SOURCE_CHARACTERS
        }
    }

    def 'the default refuses the padded table before retaining source or nodes'() {
        given:
        MarkdownBudget budget = budgetFor(MarkdownLimits.builder())
        RecordingMemberWork work = new RecordingMemberWork()
        budget.memberWork(work)

        when:
        MarkdownParse result = MarkdownParsing.parse(LARGE_TABLE, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.TABLE_LIMIT)
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == LARGE_TABLE.length()
            work.total(MarkdownBudget.Work.TABLE_CELLS) == 0
            budget.retainedSourceCharacters() == 0
        }
    }

    def 'raised public table and node limits admit the full padded table'() {
        given:
        MarkdownBudget budget = budgetFor(MarkdownLimits.builder()
                .maximumTableCells(PREFLIGHT_CELLS)
                .maximumNodes(PADDED_TABLE_NODES))

        when:
        MarkdownParse result = MarkdownParsing.parse(LARGE_TABLE, budget)

        then:
        MarkdownTree tree = parsedTree(result)
        Map shape = tableShape(tree.root())
        verifyAll {
            shape == expectedShape()
            tree.tableCellBound() == PREFLIGHT_CELLS
            budget.remainingTableCells() == 0
            budget.retainedSourceCharacters() == LARGE_TABLE.length()
        }
    }

    def 'a table with an allowance #position its preflight cost is admitted only if the full cost fits'() {
        given:
        MarkdownBudget budget = budgetFor(MarkdownLimits.builder().maximumTableCells(limit))

        when:
        MarkdownParse result = MarkdownParsing.parse(SMALL_TABLE, budget)

        then:
        MarkdownRefusal refusal = result instanceof MarkdownParse.Refused ? result.reason() : null
        long bound = result instanceof MarkdownParse.Parsed ? result.tree().tableCellBound() : 0
        verifyAll {
            refusal == expectedRefusal
            bound == (fits ? SMALL_BOUND : 0)
            budget.remainingTableCells() == (fits ? limit - SMALL_BOUND : limit)
            budget.retainedSourceCharacters() == (fits ? SMALL_TABLE.length() : 0)
        }

        where:
        position | limit           || expectedRefusal
        'below'  | SMALL_BOUND - 1 || MarkdownRefusal.TABLE_LIMIT
        'at'     | SMALL_BOUND     || null
        'above'  | SMALL_BOUND + 1 || null
        fits = expectedRefusal == null
    }

    def 'the next table sees the lower remaining allowance from the selected budget or its member'() {
        given:
        MarkdownBudget budget = budgetFor(MarkdownLimits.builder().maximumTableCells(selected))
        RecordingMemberWork charges = new RecordingMemberWork()
        budget.memberWork(new CappedTableWork(charges, member))
        MarkdownTree first = parsedTree(MarkdownParsing.parse(SMALL_TABLE, budget))
        assert first.tableCellBound() == SMALL_BOUND
        long sourceBefore = budget.retainedSourceCharacters()

        when:
        MarkdownParse result = MarkdownParsing.parse(SMALL_TABLE, budget)

        then:
        MarkdownRefusal refusal = result instanceof MarkdownParse.Refused ? result.reason() : null
        long bound = result instanceof MarkdownParse.Parsed ? result.tree().tableCellBound() : 0
        verifyAll {
            refusal == expectedRefusal
            bound == (fits ? SMALL_BOUND : 0)
            charges.total(MarkdownBudget.Work.TABLE_CELLS) == (fits ? 2 * SMALL_BOUND : SMALL_BOUND)
            budget.remainingTableCells() == (fits ? 0 : SMALL_BOUND - 1)
            budget.retainedSourceCharacters() == (fits ? 2 * sourceBefore : sourceBefore)
        }

        where:
        selected            | member              || expectedRefusal
        2 * SMALL_BOUND     | 2 * SMALL_BOUND + 1 || null
        2 * SMALL_BOUND + 1 | 2 * SMALL_BOUND     || null
        2 * SMALL_BOUND - 1 | 2 * SMALL_BOUND     || MarkdownRefusal.TABLE_LIMIT
        2 * SMALL_BOUND     | 2 * SMALL_BOUND - 1 || MarkdownRefusal.TABLE_LIMIT
        fits = expectedRefusal == null
    }

    def 'a retained batch source minimum refuses before table preflight or charging'() {
        given:
        MarkdownBudget budget = budgetFor(MarkdownLimits.builder().maximumTableCells(SMALL_BOUND))
        RecordingMemberWork work = new RecordingMemberWork()
        budget.memberWork(work)
        budget.constrainRetainedSourceCharacters(SMALL_TABLE.length() - 1L)

        when:
        MarkdownParse result = MarkdownParsing.parse(SMALL_TABLE, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.SOURCE_LIMIT)
            budget.batchBound(MarkdownRefusal.SOURCE_LIMIT)
            budget.remainingTableCells() == SMALL_BOUND
            work.total(MarkdownBudget.Work.TABLE_CELLS) == 0
            budget.retainedSourceCharacters() == 0
        }
    }

    def 'a footnote table consumes its padded bound once for #references references'() {
        given:
        String source = ('x[^note] ' * references) + '\n\n[^note]: lead\n\n    ' +
                SMALL_TABLE.replace('\n', '\n    ')
        MarkdownBudget budget = budgetFor(MarkdownLimits.builder().maximumTableCells(SMALL_BOUND))

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        MarkdownTree tree = parsedTree(result)
        verifyAll {
            tree.holdsFootnotes()
            tree.tableCellBound() == SMALL_BOUND
            budget.remainingTableCells() == 0
            budget.retainedSourceCharacters() == source.length()
        }

        where:
        references << [1, 3]
    }

    private static MarkdownBudget budgetFor(MarkdownLimits.Builder builder) {
        MarkdownBudget.create(builder.build(), { false })
    }

    private static MarkdownTree parsedTree(MarkdownParse result) {
        assert result instanceof MarkdownParse.Parsed
        result.tree()
    }

    private static Map expectedShape() {
        [cells: PADDED_CELLS, rows: BODY_ROWS + 1, width: COLUMNS,
         empty: BODY_ROWS * (COLUMNS - 2), consistentWidth: true, onlyTable: true]
    }

    private static Map tableShape(Node root) {
        Node table = root.firstChild
        assert table instanceof TableBlock
        Node head = table.firstChild
        Node body = head.next
        assert body instanceof TableBody
        int width = cellCount(head.firstChild)
        int rows = 1
        int cells = width
        int empty = 0
        boolean consistentWidth = true
        for (Node row = body.firstChild; row != null; row = row.next) {
            int actualWidth = 0
            for (Node cell = row.firstChild; cell != null; cell = cell.next) {
                assert cell instanceof TableCell
                actualWidth++
                if (cell.firstChild == null) {
                    empty++
                }
            }
            rows++
            cells += actualWidth
            consistentWidth &= actualWidth == width
        }
        [cells: cells, rows: rows, width: width, empty: empty,
         consistentWidth: consistentWidth, onlyTable: table.next == null]
    }

    private static int cellCount(Node row) {
        int cells = 0
        for (Node cell = row.firstChild; cell != null; cell = cell.next) {
            assert cell instanceof TableCell
            cells++
        }
        cells
    }

    private static final class CappedTableWork implements MarkdownBudget.MemberWork {
        private final RecordingMemberWork charges
        private final long limit

        CappedTableWork(RecordingMemberWork charges, long limit) {
            this.charges = charges
            this.limit = limit
        }

        @Override
        long remaining(MarkdownBudget.Work counter) {
            counter == MarkdownBudget.Work.TABLE_CELLS ? limit - charges.total(counter) : Long.MAX_VALUE
        }

        @Override
        void charge(MarkdownBudget.Work counter, long units) {
            charges.charge(counter, units)
        }
    }
}
