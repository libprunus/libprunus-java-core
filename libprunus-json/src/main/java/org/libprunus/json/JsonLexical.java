package org.libprunus.json;

final class JsonLexical {

    static final int MINIMUM_UNESCAPED_CODE_POINT = 0x20;
    static final char QUOTE = '"';
    static final char BACKSLASH = '\\';
    static final char SOLIDUS = '/';
    static final char BACKSPACE_ESCAPE = 'b';
    static final char FORM_FEED_ESCAPE = 'f';
    static final char LINE_FEED_ESCAPE = 'n';
    static final char CARRIAGE_RETURN_ESCAPE = 'r';
    static final char TAB_ESCAPE = 't';
    static final char UNICODE_ESCAPE = 'u';

    private JsonLexical() {}

    static boolean isWhitespace(int codePoint) {
        return switch (codePoint) {
            case ' ', '\t', '\n', '\r' -> true;
            default -> false;
        };
    }
}
