package org.libprunus.ai.catalog;

import org.libprunus.core.annotation.NotApi;

public enum ToolCount {
    NONE("none"),
    SINGLE("single"),
    PARALLEL("parallel");

    private final String spelling;

    ToolCount(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
