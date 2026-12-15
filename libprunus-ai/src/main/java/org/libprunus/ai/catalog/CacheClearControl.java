package org.libprunus.ai.catalog;

import org.libprunus.core.annotation.NotApi;

public enum CacheClearControl {
    DISABLE_EXPLICIT("disable_explicit"),
    VERIFIED_ERASURE("verified_erasure"),
    CLEAR_KV("clear_kv");

    private final String spelling;

    CacheClearControl(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
