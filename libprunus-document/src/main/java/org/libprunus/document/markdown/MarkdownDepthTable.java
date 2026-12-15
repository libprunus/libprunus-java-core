package org.libprunus.document.markdown;

import static org.libprunus.document.markdown.MarkdownDepthSyntax.space;

final class MarkdownDepthTable {
    enum Continuation {
        ROW,
        PIPE_ONLY,
        NONE
    }

    private final MarkdownDepthSyntax syntax;
    private final MarkdownDepthInline inline;

    MarkdownDepthTable(MarkdownDepthSyntax syntax, MarkdownDepthInline inline) {
        this.syntax = syntax;
        this.inline = inline;
    }

    int separatorColumns() {
        int position = syntax.index;
        int columns = 0;
        int pipes = 0;
        boolean hasPipe = false;
        while (position < syntax.end) {
            char unit = syntax.readUnit(position);
            if (space(unit)) {
                position++;
            } else if (unit == '|') {
                if (++pipes > 1) {
                    return 0;
                }
                position++;
                hasPipe = true;
            } else if (unit == '-' || unit == ':') {
                if (pipes == 0 && columns != 0) {
                    return 0;
                }
                int dashes = unit == ':' ? position + 1 : position;
                position = dashes;
                while (position < syntax.end && syntax.readUnit(position) == '-') {
                    position++;
                }
                if (position == dashes) {
                    return 0;
                }
                if (position < syntax.end && syntax.readUnit(position) == ':') {
                    position++;
                }
                columns++;
                pipes = 0;
            } else {
                return 0;
            }
        }
        return hasPipe ? columns : 0;
    }

    int headerColumns(int start, int finish) {
        if (syntax.find(start, '|', finish) == finish) {
            return -1;
        }

        int nonSpace = syntax.skipSpace(start, finish);
        boolean leadingPipe = syntax.readUnit(nonSpace) == '|';
        int firstCell = leadingPipe ? nonSpace + 1 : nonSpace;
        int endOfCells = leadingPipe ? trimEnd(firstCell, finish) : finish;
        int columns = 0;
        for (int cell = firstCell; cell < endOfCells; columns++) {
            cell = cellEnd(cell, endOfCells) + 1;
        }
        return columns;
    }

    Continuation continuation() {
        int pipe = syntax.find(syntax.nonSpace, '|', syntax.end);
        if (pipe == syntax.end) {
            return Continuation.NONE;
        }
        return pipe == syntax.nonSpace && syntax.skipSpace(pipe + 1, syntax.end) == syntax.end
                ? Continuation.PIPE_ONLY
                : Continuation.ROW;
    }

    void scanRow(int start, int finish, int columns) {
        int nonSpace = syntax.skipSpace(start, finish);
        boolean leadingPipe = nonSpace < finish && syntax.readUnit(nonSpace) == '|';
        int cell = leadingPipe ? nonSpace + 1 : nonSpace;
        int endOfCells = leadingPipe ? trimEnd(cell, finish) : finish;
        for (int column = 0; column < columns && cell < endOfCells; column++) {
            int delimiter = cellEnd(cell, endOfCells);
            int startOfContent = syntax.skipSpace(cell, delimiter);
            int endOfContent = trimEnd(startOfContent, delimiter);
            inline.complete(inline.measure(startOfContent, endOfContent, 0));
            cell = delimiter + 1;
        }
    }

    private int trimEnd(int start, int finish) {
        while (finish > start && space(syntax.readUnit(finish - 1))) {
            finish--;
        }
        return finish;
    }

    private int cellEnd(int start, int finish) {
        boolean backslash = false;
        for (int position = start; position < finish; position++) {
            char unit = syntax.readUnit(position);
            if (unit == '|' && !backslash) {
                return position;
            }
            backslash = unit == '\\';
        }
        return finish;
    }
}
