package org.libprunus.document.markdown

import java.nio.CharBuffer
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.node.Node
import org.libprunus.document.markdown.fixture.ReferenceParsing
import spock.lang.Specification

class MarkdownTableBoundAlgorithmSpec extends Specification {

    private enum Container {
        BODY {
            List<String> wrap(List<String> lines) {
                lines
            }
        },
        QUOTE {
            List<String> wrap(List<String> lines) {
                lines.collect { '> ' + it }
            }
        },
        LIST {
            List<String> wrap(List<String> lines) {
                ['- ' + lines.first()] + lines.tail().collect { '  ' + it }
            }
        }

        abstract List<String> wrap(List<String> lines)
    }

    private enum Lead {
        BEGINNING([]),
        AFTER_PARAGRAPH(['intro']),
        AFTER_BLANK_LINE(['intro', ''])

        final List<String> lines

        Lead(List<String> lines) {
            this.lines = lines
        }
    }

    private enum Columns {
        SINGLE('a|', '-|', 'x|', '||', 'x|y'),
        MULTIPLE('a|b', '-|-', 'x|y', 'x|', 'x|y|z')

        final String header
        final String delimiter
        final String full
        final String missing
        final String excess

        Columns(String header, String delimiter, String full, String missing, String excess) {
            this.header = header
            this.delimiter = delimiter
            this.full = full
            this.missing = missing
            this.excess = excess
        }
    }

    private enum DataRow {
        FULL {
            String line(Columns columns) {
                columns.full
            }
        },
        MISSING {
            String line(Columns columns) {
                columns.missing
            }
        },
        EXCESS {
            String line(Columns columns) {
                columns.excess
            }
        },
        PIPE_ONLY {
            String line(Columns columns) {
                '|'
            }
        }

        abstract String line(Columns columns)
    }

    private static String sourceOf(
            Container container, Lead lead, Columns columns, DataRow dataRow) {
        (lead.lines + container.wrap([
            columns.header,
            columns.delimiter,
            dataRow.line(columns)
        ])).join('\n')
    }

    def 'bounds the #columns #dataRow table in #container with a #lead lead'() {
        given:
        String source = sourceOf(container, lead, columns, dataRow)

        when:
        long bound = MarkdownTableBound.of(source, Long.MAX_VALUE)

        then:
        verifyAll {
            bound == expected
            MarkdownTableBound.of(source, expected) == expected
            MarkdownTableBound.of(source, expected - 1) > expected - 1
        }

        where:
        [container, lead, row] << [
            Container.values().toList(),
            Lead.values().toList(),
            [
                [Columns.SINGLE, DataRow.FULL, 3, 4, 3],
                [Columns.SINGLE, DataRow.MISSING, 3, 4, 3],
                [Columns.SINGLE, DataRow.EXCESS, 3, 4, 3],
                [Columns.SINGLE, DataRow.PIPE_ONLY, 3, 4, 3],
                [Columns.MULTIPLE, DataRow.FULL, 6, 8, 6],
                [Columns.MULTIPLE, DataRow.MISSING, 6, 8, 6],
                [Columns.MULTIPLE, DataRow.EXCESS, 6, 8, 6],
                [Columns.MULTIPLE, DataRow.PIPE_ONLY, 6, 8, 6]
            ]
        ].combinations()
        columns = row[0]
        dataRow = row[1]
        expected = row[2 + lead.ordinal()]
    }

    def 'physical line endings blank lines and delimiter columns determine each run bound'() {
        when:
        long bound = MarkdownTableBound.of(source, Long.MAX_VALUE)

        then:
        bound == expected

        where:
        source                           || expected
        'a|b\n-|- \nx|y'                 || 6
        'a|b\r\n-|- \r\nx|y'             || 6
        'a|b\r-|- \rx|y'                 || 6
        'a|b\n\n\nc|d\n-|- \ne|f'        || 6
        'a|b\n \t\nc|d\n-|- \ne|f'       || 6
        '> a|b\n> -|-\n>\n> x|y'         || 4
        '- a|b\n  -|-\n  x|y'            || 6
        'plain\ntext'                    || 0
        'plain\n\ntext'                  || 0
        '`a|b`\n-|- \nx|y'               || 6
        'a\\|b\n-|- \nx|y'              || 6
        'a|b\n-|- \n|'                   || 6
    }

    def 'a blank run and a run without a delimiter row contribute no cells'() {
        when:
        long bound = MarkdownTableBound.of(source, Long.MAX_VALUE)

        then:
        bound == 0

        where:
        source << ['', '\n\r\n\r', 'plain text', 'plain\n\nmore text', ' \t\n\t ']
    }

    def 'bounds separate runs by the selected source range and remaining cell allowance'() {
        given:
        String first = 'a|b\n-|- \nx|y\n\n'
        String second = 'c|d\n-|- \ne|f'
        String source = first + second
        long secondBound = 6
        long totalBound = 12

        when:
        long within = MarkdownTableBound.of(source, totalBound)
        long over = MarkdownTableBound.of(source, totalBound - 1)
        long ranged = MarkdownTableBound.of(
                CharBuffer.wrap(source, first.length(), source.length()),
                Long.MAX_VALUE)

        then:
        verifyAll {
            within == totalBound
            over > totalBound - 1
            ranged == secondBound
            MarkdownTableBound.of(source, Long.MAX_VALUE) == totalBound
        }
    }

    def 'the conservative bound covers the cells in the stock parser tree'() {
        given:
        String source = container.wrap([
            columns.header,
            columns.delimiter,
            columns.full
        ]).join('\n')

        when:
        Node root = ReferenceParsing.parse(source)

        then:
        long cells = tableCells(root)
        long bound = MarkdownTableBound.of(source, Long.MAX_VALUE)
        verifyAll {
            cells == expectedCells
            bound >= cells
            bound == expectedBound
        }

        where:
        [container, row] << [
            Container.values().toList(),
            [[Columns.SINGLE, 2, 3], [Columns.MULTIPLE, 4, 6]]
        ].combinations()
        columns = row[0]
        expectedCells = row[1]
        expectedBound = row[2]
    }

    private static long tableCells(Node node) {
        long count = node instanceof TableCell ? 1 : 0
        for (Node child = node.firstChild; child != null; child = child.next) {
            count += tableCells(child)
        }
        count
    }
}
