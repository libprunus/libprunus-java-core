package org.libprunus.ai.catalog;

import org.libprunus.core.annotation.NotApi;

public enum CacheReuseControl {
    AUTOMATIC("automatic"),
    OPTIMIZATION_KEY("optimization_key"),
    EXPLICIT_MARKER("explicit_marker"),
    SLOT_AFFINITY("slot_affinity");

    private final String spelling;

    CacheReuseControl(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
