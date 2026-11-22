package org.libprunus.document.word

import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.commonmark.node.Node
import org.libprunus.document.word.fixture.NestedShape
import org.libprunus.document.word.fixture.WordLimitsBuilder
import spock.lang.Specification

class MarkdownScanSpec extends Specification {
    private static final long UNBOUNDED_CELLS = Long.MAX_VALUE
    private static final List<String> TABLE_DEFINITION_ROWS = ['|a|b|', '|-|-|', 'x']
    private static final String TABLE_DEFINITION = tableDefinition('1')
    private static final int TABLE_DEFINITION_COLUMNS = TABLE_DEFINITION_ROWS[1].count('|') - 1
    private static final int TABLE_DEFINITION_LINES = TABLE_DEFINITION_ROWS.size()
    private static final int TABLE_DEFINITION_CELLS = TABLE_DEFINITION_COLUMNS * TABLE_DEFINITION_LINES

    private XWPFDocument document = new XWPFDocument()

    def cleanup() {
        document.close()
    }

    private static String tableDefinition(String label) {
        "[^${label}]: lead\n\n" + TABLE_DEFINITION_ROWS.collect { '    ' + it }.join('\n')
    }

    private Node treeOf(String markdown) {
        new MarkdownValues(document, WordLimitsBuilder.limits()).parse(new NamedValue('note', markdown)).markdown().tree
    }

    private MarkdownScan scanOf(String markdown, int maximumNesting, long cellLimit = UNBOUNDED_CELLS) {
        MarkdownScan.of(treeOf(markdown), markdown, maximumNesting, cellLimit)
    }

    def 'nesting up to the limit is not too deep and one level past it is'() {
        expect:
        verifyAll {
            !scanOf(shape.markdown(limit), limit).tooDeep()
            scanOf(shape.markdown(limit + 1), limit).tooDeep()
        }

        where:
        [shape, limit] << [NestedShape.values().toList(), [1, 2, 3]].combinations()
    }

    def 'quotes and lists beside each other do not add up and each nesting is counted from the top'() {
        expect:
        !scanOf('> a\n\n- b\n\n> c\n\n1. d', 1).tooDeep()
    }

    def 'a value without footnotes has no definitions no references and copies nothing'() {
        when:
        MarkdownScan scan = scanOf('# Title\n\nPlain *text* and [a link](https://example.org/x).', 3)

        then:
        verifyAll {
            !scan.tooDeep()
            scan.referenced().isEmpty()
            scan.references() == 0
            scan.copiedCharacters() == 0
            scan.copiedCells() == 0
        }
    }

    def 'a reference is resolved to the first definition of its label wherever it stands whatever the case of the label'() {
        when:
        MarkdownScan scan = scanOf('x[^A] y[^b]\n\n> [^a]: quoted\n\n- [^B]: listed\n\n[^A]: again\n\n[^b]: again too', 3)

        then:
        verifyAll {
            scan.referenced().keySet() == ['A', 'b'] as Set
            scan.referenced()['A'].label == 'a'
            scan.referenced()['b'].label == 'B'
        }
    }

    def 'a reference is resolved the way the parser resolves it whatever surrounds or folds its label'() {
        when:
        MarkdownScan scan = scanOf("x[^${reference}]\n\n[^${definition}]: Note.", 3)

        then:
        verifyAll {
            scan.references() == 1
            scan.referenced().keySet() == [reference] as Set
            scan.referenced()[reference].label == definition
        }

        where:
        reference | definition
        ' 1 '     | '1'
        '1  '     | '1'
        'ss'      | 'SS'
        'ß'       | 'SS'
        'Ab'      | 'aB'
    }

    def 'a label is normalized by trimming folding case and collapsing a run of spaces tabs and line ends to one space'() {
        expect:
        MarkdownScan.normalized(label) == expected

        where:
        label               || expected
        ''                  || ''
        ' a '               || 'A'
        'MiXed'             || 'MIXED'
        'a  b'              || 'A B'
        'a \t\r\n b'        || 'A B'
        'ß'                 || 'SS'
        'a\u00A0b'          || 'A\u00A0B'
    }

    def 'a reference is counted for the definition of its label and a label with no definition is no reference'() {
        when:
        MarkdownScan scan = scanOf('x[^a] y[^A] z[^missing]\n\n| t |\n|---|\n| c[^a] |\n\n[^a]: Note.', 3)

        then:
        verifyAll {
            scan.references() == 3
            scan.copiedCharacters() == 2 * '[^a]: Note.'.length()
        }
    }

    def 'a reference written inside a definition is not counted'() {
        when:
        MarkdownScan scan = scanOf('Alpha[^a].\n\n[^a]: See[^b].\n\n[^b]: Second.', 3)

        then:
        verifyAll {
            scan.references() == 1
            scan.copiedCharacters() == 0
        }
    }

    def 'every reference after the first copies the whole source span of the definition including its line ends and blank lines'() {
        when:
        MarkdownScan scan = scanOf('a[^1] b[^1] c[^1]\n\n' + definition, 3)

        then:
        verifyAll {
            scan.references() == 3
            scan.copiedCharacters() == 2 * definition.length()
        }

        where:
        definition << ['[^1]: one', '[^1]: one\n    two', '[^1]: one\r\n    two', '[^1]: one\n\n    two', '[^1]: one\n\n\n    two\n\n    three']
    }

    def 'every reference after the first copies the cells of the table in the definition and a reference to a definition without a table copies none'() {
        when:
        MarkdownScan scan = scanOf(references.join(' ') + '\n\n' + definition, 3)

        then:
        verifyAll {
            scan.references() == references.size()
            scan.copiedCells() == (references.size() - 1) * expectedCellsPerCopy
        }

        where:
        references                  | definition       || expectedCellsPerCopy
        ['a[^1]']                   | TABLE_DEFINITION || TABLE_DEFINITION_CELLS
        ['a[^1]', 'b[^1]']          | TABLE_DEFINITION || TABLE_DEFINITION_CELLS
        ['a[^1]', 'b[^1]', 'c[^1]'] | TABLE_DEFINITION || TABLE_DEFINITION_CELLS
        ['a[^1]', 'b[^1]', 'c[^1]'] | '[^1]: one'      || 0
    }

    def 'copied cells are counted only up to the cell limit and a limit passed is reported by a count above it'() {
        when:
        MarkdownScan scan = scanOf('a[^1] b[^1] c[^1] d[^1]\n\n' + TABLE_DEFINITION, 3, TABLE_DEFINITION_CELLS)

        then:
        scan.copiedCells() > TABLE_DEFINITION_CELLS
    }

    def 'once the copies of one definition pass the cell limit the cells of the next definition are not added'() {
        given:
        int copiesOfEach = 2
        String references = (['a[^1]'] * (copiesOfEach + 1) + ['b[^2]'] * (copiesOfEach + 1)).join(' ')

        when:
        MarkdownScan scan = scanOf(references + '\n\n' + tableDefinition('1') + '\n\n' + tableDefinition('2'), 3, TABLE_DEFINITION_CELLS)

        then:
        verifyAll {
            scan.references() == 2 * (copiesOfEach + 1)
            scan.copiedCells() == copiesOfEach * TABLE_DEFINITION_CELLS
        }
    }

    def 'a definition nobody references copies nothing'() {
        when:
        MarkdownScan scan = scanOf('Alpha.\n\n[^1]: Unused.', 3)

        then:
        verifyAll {
            scan.referenced().isEmpty()
            scan.references() == 0
            scan.copiedCharacters() == 0
        }
    }

    def 'a value too deep is refused before its references are counted'() {
        when:
        MarkdownScan scan = scanOf('a[^1]\n\n[^1]: > - deep', 1)

        then:
        verifyAll {
            scan.tooDeep()
            scan.references() == 0
        }
    }
}
