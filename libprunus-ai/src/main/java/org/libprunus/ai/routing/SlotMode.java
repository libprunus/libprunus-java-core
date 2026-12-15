package org.libprunus.ai.routing;

import org.libprunus.core.annotation.NotApi;

public enum SlotMode {
    AFFINITY("affinity"),
    EXCLUSIVE("exclusive");

    private final String spelling;

    SlotMode(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
