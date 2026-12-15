package org.libprunus.ai.catalog;

import org.libprunus.core.annotation.NotApi;

public enum AnswerKind {
    TEXT("text"),
    JSON_OBJECT("json_object"),
    JSON_TEXT("json_text"),
    JSON_SCHEMA("json_schema");

    private final String spelling;

    AnswerKind(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
