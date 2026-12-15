package org.libprunus.ai.catalog;

import org.libprunus.core.annotation.NotApi;

public enum InvocationKind {
    INITIAL("initial"),
    CONTINUATION("continuation"),
    ANSWER_ONLY("answer_only");

    private final String spelling;

    InvocationKind(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
