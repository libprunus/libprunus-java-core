package org.libprunus.ai.identity;

import org.libprunus.core.annotation.NotApi;

public enum Operation {
    GENERATE("generate"),
    EMBED("embed"),
    RERANK("rerank");

    private final String spelling;

    Operation(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
