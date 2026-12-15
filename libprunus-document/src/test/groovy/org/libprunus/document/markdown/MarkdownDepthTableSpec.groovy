package org.libprunus.document.markdown

import org.libprunus.document.markdown.MarkdownDepthTable.Continuation
import org.libprunus.document.rendering.MarkdownLimits
import spock.lang.Specification

class MarkdownDepthTableSpec extends Specification {
    private static final int PARSER_BOUND = MarkdownLimits.PARSER_NESTING
    private static final int ONE_COLUMN = 1

    def 'counts separator columns only when cells contain dashes and the pipe boundaries are valid'() {
        given:
        MarkdownDepthSyntax syntax = line(separator)
        MarkdownDepthTable table = new MarkdownDepthTable(syntax, new MarkdownDepthInline(syntax, PARSER_BOUND))

        when:
        int columns = table.separatorColumns()

        then:
        columns == expected

        where:
        separator || expected
        '-:|:-'   || 2
        '-|-|-'   || 3
        '-|-'     || 2
        '-||-'    || 0
        '|- -|'   || 0
        '|:|-|'   || 0
        '---'     || 0
    }

    def 'counts header cells only when the header contains a pipe'() {
        given:
        MarkdownDepthSyntax syntax = line(header)
        MarkdownDepthTable table = new MarkdownDepthTable(syntax, new MarkdownDepthInline(syntax, PARSER_BOUND))

        when:
        int columns = table.headerColumns(0, header.length())

        then:
        columns == expected

        where:
        header       || expected
        'a|b'        || 2
        'a|b|c'      || 3
        'a'          || -1
        '|'          || 0
        '|a\\|b|c|'  || 2
    }

    def 'distinguishes a table row from a lone pipe and a line without a pipe'() {
        given:
        MarkdownDepthSyntax syntax = line(source)
        MarkdownDepthTable table = new MarkdownDepthTable(syntax, new MarkdownDepthInline(syntax, PARSER_BOUND))

        when:
        Continuation result = table.continuation()

        then:
        result == expected

        where:
        source      || expected
        'c|d'       || Continuation.ROW
        '  |c'      || Continuation.ROW
        '  |\t '    || Continuation.PIPE_ONLY
        '|'         || Continuation.PIPE_ONLY
        'plain'     || Continuation.NONE
        ''          || Continuation.NONE
    }

    def 'scans only the supplied table cell range and leaves an empty range uncharged'() {
        given:
        String source = ' ' + '['.repeat(PARSER_BOUND + 1)
        MarkdownDepthSyntax syntax = line(source)
        MarkdownDepthInline inline = new MarkdownDepthInline(syntax, PARSER_BOUND)
        MarkdownDepthTable table = new MarkdownDepthTable(syntax, inline)

        when:
        table.scanRow(0, finish, ONE_COLUMN)

        then:
        inline.exceeded() == exceeded

        where:
        finish           || exceeded
        0                || false
        1                || false
        PARSER_BOUND     || false
        PARSER_BOUND + 1 || false
        PARSER_BOUND + 2 || true
    }

    private static MarkdownDepthSyntax line(String source) {
        MarkdownDepthSyntax syntax = new MarkdownDepthSyntax(source)
        syntax.beginLine(0, source.length())
        syntax.findNonSpace()
        return syntax
    }
}
