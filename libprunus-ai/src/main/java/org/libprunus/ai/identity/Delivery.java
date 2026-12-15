package org.libprunus.ai.identity;

import org.libprunus.core.annotation.NotApi;

public enum Delivery {
    SINGLE("single"),
    STREAM("stream"),
    BATCH("batch");

    private final String spelling;

    Delivery(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
