package org.libprunus.document.markdown

import java.nio.CharBuffer
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.node.Node
import org.libprunus.document.markdown.fixture.RecordingMemberWork
import org.libprunus.document.rendering.MarkdownLimits
import org.libprunus.document.rendering.MarkdownRefusal
import spock.lang.Specification

class MarkdownTableBoundSpec extends Specification {
    private static final MarkdownLimits DEFAULT_LIMITS = MarkdownLimits.builder().build()
    private static final String AFFORDABLE_TABLE = 'a|b\n-|- \nx|y'
    private static final long AFFORDABLE_BOUND = 6
    private static final long AFFORDABLE_NODES = 14

    private static long retainedNodes(Node node) {
        long count = 1
        for (Node child = node.firstChild; child != null; child = child.next) {
            count += retainedNodes(child)
        }
        count
    }

    def 'the cells of a run of lines between blank lines are bounded by its widest delimiter row times its non-blank lines'() {
        expect:
        verifyAll {
            MarkdownTableBound.of(source, cells) <= cells
            MarkdownTableBound.of(source, cells - 1) > cells - 1
        }

        where:
        source                                                      || cells
        '|a|b|\n|-|-|\n|1|2|\n|3|4|'                                || 8
        '|a|\n|-|\n'                                                || 2
        'text\n|a|\n|-|\nx'                                         || 4
        'a\n|-|\nx'                                                 || 3
        '|-|\nx'                                                    || 2
        'a|b|c\n|:-:|---|-:|\nx'                                    || 9
        'a|b\n-|-\nx'                                               || 6
        '- |a|\n\t|-|\n\tx'                                         || 3
        '> |a|b|\n> |-|-|\n> x'                                     || 6
        '> > |a|\n> > |-|\n> > x'                                   || 3
        '- |a|b|\n  |-|-|\n  x\n  y'                                || 8
        '|a|\n|-|\nx\n\ny\nz'                                       || 3
        '|a|\n|-|\n   \nx'                                          || 2
        '> |a|\n> |-|\n>\n> x'                                      || 2
        '|a|\n|-|\n\n|a|b|c|\n|-|-|-|\nx'                           || 11
        'a|b\n\n|-|\nx'                                             || 2
        '|a|\n|-|\n|-|\n|-|'                                        || 4
        '|a|\n|-|\n|a|b|\n|-|-|'                                    || 8
        '|a|\n|-|\n|\n|a|b|c|\n|-|-|-|\nx'                          || 18
        '|a|\n|-|\n# h\n|a|b|c|\n|-|-|-|\nx'                        || 18
        '|a|b|\r\n|-|-|\r\nx\r\n'                                   || 6
        '|a|b|\r|-|-|\rx'                                           || 6
        '|a|\r\n|-|\r\n\r\nx'                                       || 2
        '|a|\n|-|\r'                                                || 2
    }

    def 'any run without a delimiter row contributes zero'() {
        expect:
        MarkdownTableBound.of(source, Long.MAX_VALUE) == cells

        where:
        source                 || cells
        ''                     || 0
        '\n\n'                 || 0
        '|a|\n---\nx'         || 0
        '|a|\n|-x|\nx'        || 0
        '|a|\n| |\nx'         || 0
        '|a|\n|:|\nx'         || 0
        'plain text only'      || 0
    }

    def 'of sums the cells of the lines inside the range only'() {
        given:
        String lead = 'text\n\n|a|b|\n|-|-|\nx\n\n'
        String tail = '|a|\n|-|\nz'
        String source = lead + tail

        expect:
        verifyAll {
            MarkdownTableBound.of(
                    CharBuffer.wrap(source, lead.length(), source.length()),
                    Long.MAX_VALUE) == 3
            MarkdownTableBound.of(
                    CharBuffer.wrap(source, 0, lead.length()),
                    Long.MAX_VALUE) == 6
            MarkdownTableBound.of(source, Long.MAX_VALUE) == 9
        }
    }

    def 'of is exact up to the limit and returns a count above the limit once the limit is passed'() {
        expect:
        verifyAll {
            MarkdownTableBound.of(source, cells) == cells
            MarkdownTableBound.of(source, cells - 1) > cells - 1
        }

        where:
        source                      || cells
        '|a|b|c|\n|-|-|-|\nx\ny' || 12
    }

    def 'parses an affordable table once at its cell bound'() {
        given:
        MarkdownLimits limits = MarkdownLimits.builder()
                .maximumTableCells(AFFORDABLE_BOUND)
                .build()
        RecordingMemberWork work = new RecordingMemberWork()
        MarkdownBudget budget = MarkdownBudget.create(limits, { false })
        budget.memberWork(work)

        when:
        MarkdownParse result = MarkdownParsing.parse(AFFORDABLE_TABLE, budget)

        then:
        MarkdownParse.Parsed parsed = result as MarkdownParse.Parsed
        Node table = parsed.tree().root().firstChild
        verifyAll {
            table instanceof TableBlock
            table.next == null
            work.total(MarkdownBudget.Work.SOURCE_CHARACTERS) == AFFORDABLE_TABLE.length()
            work.total(MarkdownBudget.Work.TABLE_CELLS) == AFFORDABLE_BOUND
            retainedNodes(parsed.tree().root()) == AFFORDABLE_NODES
        }
    }

    def 'refuses the overbound table control before parser entry'() {
        given:
        MarkdownLimits limits = MarkdownLimits.builder()
                .maximumTableCells(AFFORDABLE_BOUND - 1)
                .build()
        RecordingMemberWork work = new RecordingMemberWork()
        MarkdownBudget budget = MarkdownBudget.create(limits, { false })
        budget.memberWork(work)

        when:
        MarkdownParse result = MarkdownParsing.parse(AFFORDABLE_TABLE, budget)

        then:
        verifyAll {
            result == new MarkdownParse.Refused(MarkdownRefusal.TABLE_LIMIT)
            budget.retainedSourceCharacters() == 0
        }
    }

    def 'a table at the full call cell bound passes the fixed per-table parser limit'() {
        given:
        long callBound = DEFAULT_LIMITS.maximumTableCells()
        int side = (int) Math.sqrt(callBound)
        int bodyRows = side - 2
        long expectedRetainedNodes = 5L + bodyRows + 2L * (bodyRows + 1)
        assert (long) side * side == callBound
        String source = 'a|\n' + ('-|' * side) + ('\nx|' * bodyRows)
        assert source.length() <= DEFAULT_LIMITS.maximumSourceCharacters()
        assert MarkdownTableBound.of(source, Long.MAX_VALUE) == callBound
        RecordingMemberWork work = new RecordingMemberWork()
        MarkdownBudget budget = MarkdownBudget.create(DEFAULT_LIMITS, { false })
        budget.memberWork(work)

        when:
        MarkdownParse result = MarkdownParsing.parse(source, budget)

        then:
        MarkdownParse.Parsed parsed = result as MarkdownParse.Parsed
        verifyAll {
            parsed.tree().root().firstChild instanceof TableBlock
            work.total(MarkdownBudget.Work.TABLE_CELLS) == callBound
            retainedNodes(parsed.tree().root()) == expectedRetainedNodes
        }
    }
}
