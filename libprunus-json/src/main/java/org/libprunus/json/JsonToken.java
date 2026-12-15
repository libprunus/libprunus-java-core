package org.libprunus.json;

public enum JsonToken {
    START_OBJECT(false),
    END_OBJECT(false),
    START_ARRAY(false),
    END_ARRAY(false),
    MEMBER_NAME(true),
    STRING(true),
    NUMBER(true),
    TRUE(false),
    FALSE(false),
    NULL(false);

    private final boolean requiresText;

    JsonToken(boolean requiresText) {
        this.requiresText = requiresText;
    }

    boolean requiresText() {
        return requiresText;
    }
}
