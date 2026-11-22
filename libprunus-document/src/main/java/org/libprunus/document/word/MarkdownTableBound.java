package org.libprunus.document.word;

final class MarkdownTableBound {
    private enum LineKind {
        BLANK,
        CONTENT,
        DELIMITER
    }

    private final CharSequence source;
    private int runLines;
    private int runColumns;
    private long cells;

    private MarkdownTableBound(CharSequence source) {
        this.source = source;
    }

    // A table sits inside one run of lines between blank lines and is no wider than the run's widest delimiter row.
    static long of(CharSequence source, int from, int to, long limit) {
        return new MarkdownTableBound(source).sum(from, to, limit);
    }

    private long sum(int from, int to, long limit) {
        int start = from;
        while (start < to) {
            int end = lineEnd(start, to);
            LineKind lineKind = lineKindOf(start, end);
            accept(lineKind, lineKind == LineKind.DELIMITER ? dashRuns(start, end) : 0);
            long total = cells + (long) runColumns * runLines;
            if (total > limit) {
                return total;
            }
            start = end + terminatorLength(end, to);
        }
        return cells + (long) runColumns * runLines;
    }

    private void accept(LineKind lineKind, int columns) {
        if (lineKind == LineKind.BLANK) {
            cells += (long) runColumns * runLines;
            runColumns = 0;
            runLines = 0;
            return;
        }
        runLines++;
        runColumns = Math.max(runColumns, columns);
    }

    private int lineEnd(int from, int to) {
        int index = from;
        while (index < to && source.charAt(index) != '\n' && source.charAt(index) != '\r') {
            index++;
        }
        return index;
    }

    private int terminatorLength(int end, int to) {
        if (end == to) {
            return 0;
        }
        return source.charAt(end) == '\r' && end + 1 < to && source.charAt(end + 1) == '\n' ? 2 : 1;
    }

    private LineKind lineKindOf(int from, int end) {
        int index = firstContent(from, end);
        if (index == end) {
            return LineKind.BLANK;
        }
        boolean piped = false;
        boolean separator = true;
        boolean dashed = false;
        for (; index < end; index++) {
            switch (source.charAt(index)) {
                case '|' -> piped = true;
                case '-' -> dashed = true;
                case ':', ' ', '\t' -> {}
                default -> separator = false;
            }
        }
        return separator && piped && dashed ? LineKind.DELIMITER : LineKind.CONTENT;
    }

    private int dashRuns(int from, int end) {
        int dashRuns = 0;
        char previous = 0;
        for (int index = firstContent(from, end); index < end; index++) {
            char current = source.charAt(index);
            dashRuns += current == '-' && previous != '-' ? 1 : 0;
            previous = current;
        }
        return dashRuns;
    }

    private int firstContent(int from, int end) {
        int index = from;
        while (index < end && isIgnoredPrefix(source.charAt(index))) {
            index++;
        }
        return index;
    }

    private static boolean isIgnoredPrefix(char character) {
        return character == ' ' || character == '\t' || character == '>';
    }
}
