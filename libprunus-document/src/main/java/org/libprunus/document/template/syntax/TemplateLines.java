package org.libprunus.document.template.syntax;

final class TemplateLines {
    private TemplateLines() {}

    static int breakLength(String text, int index) {
        char character = text.charAt(index);
        if (!isBreak(character)) {
            return 0;
        }
        return character == '\r' && index + 1 < text.length() && text.charAt(index + 1) == '\n' ? 2 : 1;
    }

    static int indentationBefore(String text, int markerStart) {
        int position = markerStart;
        while (position > 0 && isIndentation(text.charAt(position - 1))) {
            position--;
        }
        return position == 0 || isBreak(text.charAt(position - 1)) ? markerStart - position : -1;
    }

    static int trailingBreakAfter(String text, int markerEnd) {
        int position = markerEnd;
        while (position < text.length() && isIndentation(text.charAt(position))) {
            position++;
        }
        if (position == text.length()) {
            return position - markerEnd;
        }
        int breakLength = breakLength(text, position);
        return breakLength == 0 ? -1 : position - markerEnd + breakLength;
    }

    private static boolean isIndentation(char character) {
        return character == ' ' || character == '\t';
    }

    private static boolean isBreak(char character) {
        return character == '\n' || character == '\r';
    }
}
