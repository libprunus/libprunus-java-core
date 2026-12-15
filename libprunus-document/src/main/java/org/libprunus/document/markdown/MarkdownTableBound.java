package org.libprunus.document.markdown;

final class MarkdownTableBound {
    static final long PARSER_CELL_COUNT_EXCEEDED = Long.MIN_VALUE;

    private MarkdownTableBound() {}

    static long of(CharSequence source, long limit) {
        return bound(source, limit, Long.MAX_VALUE);
    }

    static long forParser(CharSequence source, long limit, int parserLimit) {
        return bound(source, limit, parserLimit);
    }

    private static long bound(CharSequence source, long limit, long parserLimit) {
        long cells = 0;
        int runLines = 0;
        int runColumns = 0;
        int length = source.length();
        for (int start = 0; start < length; ) {
            int end = lineEnd(source, start, length);
            int content = start;
            while (content < end && ignoredPrefix(source.charAt(content))) {
                content++;
            }
            if (content == end) {
                cells += (long) runLines * runColumns;
                runLines = 0;
                runColumns = 0;
            } else {
                runLines++;
                runColumns = Math.max(runColumns, delimiterColumns(source, content, end));
                long runCells = (long) runLines * runColumns;
                if (runCells > limit - cells) {
                    return limit + 1;
                }
                if (runCells > parserLimit) {
                    return PARSER_CELL_COUNT_EXCEEDED;
                }
            }
            start = end < length ? afterLine(source, end, length) : end;
        }
        return cells + (long) runLines * runColumns;
    }

    private static int lineEnd(CharSequence source, int start, int length) {
        int end = start;
        while (end < length && source.charAt(end) != '\r' && source.charAt(end) != '\n') {
            end++;
        }
        return end;
    }

    private static int afterLine(CharSequence source, int end, int length) {
        return source.charAt(end) == '\r' && end + 1 < length && source.charAt(end + 1) == '\n' ? end + 2 : end + 1;
    }

    private static boolean ignoredPrefix(char character) {
        return character == ' ' || character == '\t' || character == '>';
    }

    private static int delimiterColumns(CharSequence source, int start, int end) {
        int columns = 0;
        boolean piped = false;
        char previous = 0;
        for (int index = start; index < end; index++) {
            char character = source.charAt(index);
            switch (character) {
                case '|' -> piped = true;
                case '-' -> {
                    if (previous != '-') {
                        columns++;
                    }
                }
                case ':', ' ', '\t' -> {}
                default -> {
                    return 0;
                }
            }
            previous = character;
        }
        return piped ? columns : 0;
    }
}
