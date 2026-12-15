package org.libprunus.document.word.structure.content;

public final class WordLines {
    private WordLines() {}

    public static int terminatorFrom(String text, int from) {
        for (int index = from; index < text.length(); index++) {
            char character = text.charAt(index);
            if (character == '\n' || character == '\r') {
                return index;
            }
        }
        return -1;
    }

    /** The index just past the terminator at {@code terminator}; a carriage return and a line feed are one. */
    public static int past(String text, int terminator) {
        return text.charAt(terminator) == '\r' && text.startsWith("\n", terminator + 1)
                ? terminator + 2
                : terminator + 1;
    }
}
