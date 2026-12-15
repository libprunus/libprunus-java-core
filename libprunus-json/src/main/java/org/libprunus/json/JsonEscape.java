package org.libprunus.json;

enum JsonEscape {
    NONE(""),
    QUOTE(shortSpelling(JsonLexical.QUOTE)),
    BACKSLASH(shortSpelling(JsonLexical.BACKSLASH)),
    BACKSPACE(shortSpelling(JsonLexical.BACKSPACE_ESCAPE)),
    FORM_FEED(shortSpelling(JsonLexical.FORM_FEED_ESCAPE)),
    LINE_FEED(shortSpelling(JsonLexical.LINE_FEED_ESCAPE)),
    CARRIAGE_RETURN(shortSpelling(JsonLexical.CARRIAGE_RETURN_ESCAPE)),
    TAB(shortSpelling(JsonLexical.TAB_ESCAPE)),
    HEX(shortSpelling(JsonLexical.UNICODE_ESCAPE) + "0000");

    private final String spelling;

    JsonEscape(String spelling) {
        this.spelling = spelling;
    }

    static JsonEscape forCodePoint(int codePoint) {
        return switch (codePoint) {
            case JsonLexical.QUOTE -> QUOTE;
            case JsonLexical.BACKSLASH -> BACKSLASH;
            case '\b' -> BACKSPACE;
            case '\f' -> FORM_FEED;
            case '\n' -> LINE_FEED;
            case '\r' -> CARRIAGE_RETURN;
            case '\t' -> TAB;
            default -> codePoint < JsonLexical.MINIMUM_UNESCAPED_CODE_POINT ? HEX : NONE;
        };
    }

    int writtenCodePoints() {
        return this == NONE ? 1 : spelling.length();
    }

    String spelling() {
        return spelling;
    }

    private static String shortSpelling(char letter) {
        return "" + JsonLexical.BACKSLASH + letter;
    }
}
