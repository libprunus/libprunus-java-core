package org.libprunus.ai.catalog;

import org.libprunus.core.annotation.NotApi;

public enum CacheMechanism {
    DISABLED_EXPLICIT("disabled_explicit"),
    AUTOMATIC("automatic"),
    EXPLICIT("explicit"),
    SLOT_AFFINITY("slot_affinity");

    private final String spelling;

    CacheMechanism(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
