package org.libprunus.ai.catalog;

import org.libprunus.core.annotation.NotApi;

public enum CacheUse {
    REUSE("reuse"),
    DISABLED("disabled");

    private final String spelling;

    CacheUse(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
