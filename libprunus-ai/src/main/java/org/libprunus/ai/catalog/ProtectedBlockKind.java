package org.libprunus.ai.catalog;

import org.libprunus.core.annotation.NotApi;

public enum ProtectedBlockKind {
    THINKING("thinking"),
    REDACTED_THINKING("redacted_thinking");

    private final String spelling;

    ProtectedBlockKind(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
