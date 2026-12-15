package org.libprunus.ai.routing;

import org.libprunus.core.annotation.NotApi;

public enum CacheIsolation {
    SHARED("shared"),
    VERIFIED_PRIVATE("verified_private");

    private final String spelling;

    CacheIsolation(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
