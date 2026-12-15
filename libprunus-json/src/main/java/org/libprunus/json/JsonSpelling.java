package org.libprunus.json;

enum JsonSpelling {
    OBJECT_OPEN("{"),
    OBJECT_CLOSE("}"),
    ARRAY_OPEN("["),
    ARRAY_CLOSE("]"),
    TRUE("true"),
    FALSE("false"),
    NULL("null"),
    QUOTE("" + JsonLexical.QUOTE),
    COMMA(","),
    COLON(":"),
    NO_SEPARATOR("");

    private final String text;

    JsonSpelling(String text) {
        this.text = text;
    }

    static JsonSpelling forToken(JsonToken token) {
        if (token.requiresText()) {
            throw new IllegalArgumentException("token has a payload");
        }
        return switch (token) {
            case START_OBJECT -> OBJECT_OPEN;
            case END_OBJECT -> OBJECT_CLOSE;
            case START_ARRAY -> ARRAY_OPEN;
            case END_ARRAY -> ARRAY_CLOSE;
            case TRUE -> TRUE;
            case FALSE -> FALSE;
            case NULL -> NULL;
            default -> throw new IllegalStateException("fixed token has no spelling");
        };
    }

    String text() {
        return text;
    }

    int width() {
        return asciiWidth(text);
    }

    static int asciiWidth(String spelling) {
        return spelling.length();
    }
}
