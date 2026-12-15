package org.libprunus.ai.catalog;

import org.libprunus.core.annotation.NotApi;

public enum Pooling {
    MEAN("mean"),
    CLS("cls"),
    LAST("last");

    private final String spelling;

    Pooling(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
