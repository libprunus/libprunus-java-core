package org.libprunus.ai.catalog;

import org.libprunus.core.annotation.NotApi;

public enum ReconciliationStart {
    SENT_COMMIT("sent_commit"),
    BATCH_ACCEPTED_COMMIT("batch_accepted_commit");

    private final String spelling;

    ReconciliationStart(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
