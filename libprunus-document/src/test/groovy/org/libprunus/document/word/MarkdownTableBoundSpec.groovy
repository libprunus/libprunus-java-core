package org.libprunus.document.word

import spock.lang.Specification

class MarkdownTableBoundSpec extends Specification {

    def 'the cells of a run of lines between blank lines are bounded by its widest delimiter row times its non-blank lines'() {
        expect:
        verifyAll {
            MarkdownTableBound.of(source, 0, source.length(), cells) <= cells
            MarkdownTableBound.of(source, 0, source.length(), cells - 1) > cells - 1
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
        '- |a|\n  |-|\n  x\n  y'                                    || 4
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

    def 'a source without a delimiter row holds no table cell'() {
        expect:
        MarkdownTableBound.of(source, 0, source.length(), 0) == 0

        where:
        source << [
            '',
            '\n\n',
            '|a|\n---\nx',
            '|a|\n|-x|\nx',
            '|a|\n| |\nx',
            '|a|\n|:|\nx',
            'plain text only'
        ]
    }

    def 'of sums the cells of the lines inside the range only'() {
        given:
        String lead = 'text\n\n|a|b|\n|-|-|\nx\n\n'
        String tail = '|a|\n|-|\nz'
        String source = lead + tail

        expect:
        verifyAll {
            MarkdownTableBound.of(source, lead.length(), source.length(), Long.MAX_VALUE) == 3
            MarkdownTableBound.of(source, 0, lead.length(), Long.MAX_VALUE) == 6
            MarkdownTableBound.of(source, 0, source.length(), Long.MAX_VALUE) == 9
        }
    }

    def 'of is exact up to the limit and returns a count above the limit once the limit is passed'() {
        given:
        String source = '|a|b|c|\n|-|-|-|\nx\ny'
        int cells = 3 * 4

        expect:
        verifyAll {
            MarkdownTableBound.of(source, 0, source.length(), cells) == cells
            MarkdownTableBound.of(source, 0, source.length(), cells - 1) > cells - 1
        }
    }
}
