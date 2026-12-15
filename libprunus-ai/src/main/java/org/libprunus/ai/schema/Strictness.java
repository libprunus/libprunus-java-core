package org.libprunus.ai.schema;

import org.libprunus.core.annotation.NotApi;

public enum Strictness {
    RELAXED("relaxed"),
    STRICT("strict");

    private final String spelling;

    Strictness(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
