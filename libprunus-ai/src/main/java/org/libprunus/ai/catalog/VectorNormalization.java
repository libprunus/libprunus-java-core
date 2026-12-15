package org.libprunus.ai.catalog;

import org.libprunus.core.annotation.NotApi;

public enum VectorNormalization {
    NONE("none"),
    L2("l2");

    private final String spelling;

    VectorNormalization(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
