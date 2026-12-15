package org.libprunus.ai.catalog;

import org.libprunus.core.annotation.NotApi;

public enum ResourceUnit {
    TOKENS("tokens"),
    CODE_POINTS("code_points"),
    BYTES("bytes"),
    RECORDS("records"),
    CALLS("calls");

    private final String spelling;

    ResourceUnit(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
