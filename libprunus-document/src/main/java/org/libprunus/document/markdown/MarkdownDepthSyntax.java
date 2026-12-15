package org.libprunus.document.markdown;

final class MarkdownDepthSyntax {
    static final int CODE_INDENT = 4;
    static final String ASCII_PUNCTUATION = "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~";

    private static final int TAB_WIDTH = 4;
    static final int MINIMUM_FENCE = 3;
    private static final int MAXIMUM_HEADING_MARKERS = 6;
    private static final int MAXIMUM_LIST_DIGITS = 9;
    private static final int MAXIMUM_ITEM_INDENT = CODE_INDENT - 1 + MAXIMUM_LIST_DIGITS + 1 + CODE_INDENT;
    private static final int MINIMUM_BREAK_MARKERS = 3;

    static final class LineView {
        private final MarkdownDepthSyntax syntax;

        private LineView(MarkdownDepthSyntax syntax) {
            this.syntax = syntax;
        }

        int end() {
            return syntax.end;
        }

        int nonSpace() {
            return syntax.nonSpace;
        }

        char first() {
            return syntax.first;
        }

        boolean indented() {
            return syntax.indented();
        }

        int contentStart() {
            return syntax.contentStart();
        }

        char readUnit(int position) {
            return syntax.readUnit(position);
        }

        int find(int start, char marker) {
            return syntax.find(start, marker, syntax.end);
        }

        int afterRegexSpace(int start) {
            return skipRegexSpace(syntax.source, start, syntax.end);
        }
    }

    private final CharSequence source;
    private int whitespaceStart;
    private int whitespaceEnd;
    private boolean partialTab;

    int end;
    int index;
    int column;
    int nonSpace;
    int nonSpaceColumn;
    int indent;
    char first;
    int markerEnd;
    int listMarker;
    int listContentColumn;

    MarkdownDepthSyntax(CharSequence source) {
        this.source = source;
    }

    LineView lineView() {
        return new LineView(this);
    }

    CharSequence source() {
        return source;
    }

    void beginLine(int start, int finish) {
        end = finish;
        index = start;
        column = 0;
        partialTab = false;
        whitespaceStart = start;
        whitespaceEnd = start - 1;
    }

    char readUnit(int position) {
        char unit = source.charAt(position);
        return unit == '\0' ? '\uFFFD' : unit;
    }

    void findNonSpace() {
        if (index < whitespaceStart && !space(readUnit(index))) {
            nonSpace = index;
        } else {
            if (index == whitespaceStart - 1) {
                whitespaceStart = index;
            } else if (index < whitespaceStart || index > whitespaceEnd) {
                whitespaceStart = index;
                whitespaceEnd = skipSpace(index, end);
            }
            nonSpace = whitespaceEnd;
        }

        first = nonSpace == end ? 0 : readUnit(nonSpace);
        nonSpaceColumn = column;
        // Continuation comparisons need at most the maximum item indent.
        for (int position = index; position < nonSpace && nonSpaceColumn - column < MAXIMUM_ITEM_INDENT; position++) {
            nonSpaceColumn = advancedColumn(nonSpaceColumn, readUnit(position));
        }
        indent = nonSpaceColumn - column;
    }

    boolean blank() {
        return nonSpace == end;
    }

    boolean indented() {
        return indent >= CODE_INDENT;
    }

    void moveToNonSpace() {
        moveToIndex(nonSpace);
    }

    void moveToIndex(int target) {
        if (target == index) {
            return;
        }
        while (index < target) {
            advance();
        }
        partialTab = false;
    }

    void moveToColumn(int target) {
        while (column < target && index < end) {
            advance();
        }
        partialTab = column > target;
        if (partialTab) {
            index--;
            column = target;
        }
    }

    private void advance() {
        column = advancedColumn(column, readUnit(index++));
    }

    int contentStart() {
        return partialTab ? index + 1 : index;
    }

    int virtualSpaces() {
        return partialTab ? TAB_WIDTH - column % TAB_WIDTH : 0;
    }

    boolean quote() {
        return first == '>' && !indented();
    }

    int quoteColumn() {
        return nonSpaceColumn + (nonSpace + 1 < end && space(readUnit(nonSpace + 1)) ? 2 : 1);
    }

    boolean list(boolean inParagraph) {
        if (indented()) {
            return false;
        }
        int after = nonSpace + 1;
        int number = 1;
        char delimiter = first;
        if (first != '-' && first != '+' && first != '*') {
            if (!digit(first)) {
                return false;
            }
            number = first - '0';
            int digits = 1;
            while (after < end) {
                delimiter = readUnit(after);
                if (!digit(delimiter)) {
                    break;
                }
                if (++digits > MAXIMUM_LIST_DIGITS) {
                    return false;
                }
                number = number * 10 + delimiter - '0';
                after++;
            }
            if (after == end || delimiter != '.' && delimiter != ')') {
                return false;
            }
            after++;
        }
        if (after < end && !space(readUnit(after))) {
            return false;
        }

        int afterMarkerColumn = nonSpaceColumn + after - nonSpace;
        int contentColumn = afterMarkerColumn;
        int afterWhitespace = skipSpace(after, end);
        while (after < afterWhitespace && contentColumn - afterMarkerColumn <= CODE_INDENT) {
            contentColumn = advancedColumn(contentColumn, readUnit(after++));
        }
        boolean hasContent = afterWhitespace < end;
        if (inParagraph && (number != 1 || !hasContent)) {
            return false;
        }
        listMarker = delimiter;
        listContentColumn =
                !hasContent || contentColumn - afterMarkerColumn > CODE_INDENT ? afterMarkerColumn + 1 : contentColumn;
        return true;
    }

    boolean footnote() {
        if (indented() || first != '[' || nonSpace + 1 >= end || readUnit(nonSpace + 1) != '^') {
            return false;
        }
        int labelStart = nonSpace + 2;
        for (int position = labelStart; position < end; position++) {
            char unit = readUnit(position);
            if (space(unit)) {
                return false;
            }
            if (unit == ']') {
                if (position == labelStart || position + 1 >= end || readUnit(position + 1) != ':') {
                    return false;
                }
                markerEnd = skipSpace(position + 2, end);
                return true;
            }
        }
        return false;
    }

    boolean atxHeading() {
        if (indented() || first != '#') {
            return false;
        }
        int after = run(nonSpace, '#');
        if (after - nonSpace > MAXIMUM_HEADING_MARKERS || after < end && !space(readUnit(after))) {
            return false;
        }
        markerEnd = skipRegexSpace(source, after, end);
        return true;
    }

    int atxContentEnd() {
        int retained = markerEnd;
        boolean closingRunAllowed = true;
        int position = markerEnd;
        while (position < end) {
            char unit = readUnit(position);
            if (unit == '#' && closingRunAllowed) {
                int afterHashes = run(position, '#');
                position = skipRegexSpace(source, afterHashes, end);
                if (position < end) {
                    retained = position;
                }
                closingRunAllowed = position > afterHashes;
            } else {
                position++;
                closingRunAllowed = space(unit);
                if (!closingRunAllowed) {
                    retained = position;
                }
            }
        }
        return retained;
    }

    boolean setextHeading() {
        return !indented() && (first == '-' || first == '=') && skipSpace(run(nonSpace, first), end) == end;
    }

    boolean fence() {
        if (indented() || first != '`' && first != '~') {
            return false;
        }
        markerEnd = run(nonSpace, first);
        return markerEnd - nonSpace >= MINIMUM_FENCE && (first != '`' || find(markerEnd, '`', end) == end);
    }

    boolean closesFence(char marker, int length) {
        if (indented() || first != marker) {
            return false;
        }
        int after = run(nonSpace, first);
        return after - nonSpace >= length && skipSpace(after, end) == end;
    }

    boolean thematicBreak() {
        if (indented() || first != '-' && first != '_' && first != '*') {
            return false;
        }
        int markers = 0;
        for (int position = nonSpace; position < end; position++) {
            char unit = readUnit(position);
            if (unit == first) {
                markers++;
            } else if (!space(unit)) {
                return false;
            }
        }
        return markers >= MINIMUM_BREAK_MARKERS;
    }

    private int run(int start, char marker) {
        int position = start;
        while (position < end && readUnit(position) == marker) {
            position++;
        }
        return position;
    }

    int find(int start, char marker, int finish) {
        int position = start;
        while (position < finish && readUnit(position) != marker) {
            position++;
        }
        return position;
    }

    int skipSpace(int start, int finish) {
        int position = start;
        while (position < finish && space(readUnit(position))) {
            position++;
        }
        return position;
    }

    static int skipRegexSpace(CharSequence source, int start, int finish) {
        int position = start;
        while (position < finish && regexSpace(source.charAt(position))) {
            position++;
        }
        return position;
    }

    private static int advancedColumn(int column, char unit) {
        return column + (unit == '\t' ? TAB_WIDTH - column % TAB_WIDTH : 1);
    }

    static boolean digit(char unit) {
        return unit >= '0' && unit <= '9';
    }

    static int decimalDigits(int number) {
        int digits = 1;
        for (int remaining = number; remaining >= 10; remaining /= 10) {
            digits++;
        }
        return digits;
    }

    static boolean space(char unit) {
        return unit == ' ' || unit == '\t';
    }

    static boolean regexSpace(char unit) {
        return space(unit) || unit >= '\n' && unit <= '\r';
    }
}
