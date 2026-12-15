package org.libprunus.ai.catalog;

import org.libprunus.core.annotation.NotApi;

public enum Residency {
    DECLARED_REGION("declared_region"),
    PINNED_REGION("pinned_region");

    private final String spelling;

    Residency(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
