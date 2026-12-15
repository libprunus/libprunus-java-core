package org.libprunus.ai.catalog;

import org.libprunus.core.annotation.NotApi;

public enum Preservation {
    AS_RECEIVED("as_received"),
    NOT_APPLICABLE("not_applicable");

    private final String spelling;

    Preservation(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
