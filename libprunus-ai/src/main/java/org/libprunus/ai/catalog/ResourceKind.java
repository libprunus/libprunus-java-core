package org.libprunus.ai.catalog;

import org.libprunus.core.annotation.NotApi;

public enum ResourceKind {
    INPUT("input"),
    OUTPUT("output"),
    SHARED_WINDOW("shared_window"),
    REQUEST("request"),
    CUMULATIVE_RECEPTION("cumulative_reception"),
    CONCURRENCY("concurrency");

    private final String spelling;

    ResourceKind(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
