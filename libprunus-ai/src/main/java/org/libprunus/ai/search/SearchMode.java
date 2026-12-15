package org.libprunus.ai.search;

import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;

public enum SearchMode {
    OFF("off"),
    OFFLINE("offline"),
    NETWORK("network");

    private final String spelling;

    SearchMode(String spelling) {
        this.spelling = spelling;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }

    boolean isActive() {
        return switch (this) {
            case OFF -> false;
            case OFFLINE, NETWORK -> true;
        };
    }

    @NotApi
    public static void requireActive(SearchMode value, String message) {
        SearchMode mode = BuilderLifecycle.require(value, "search mode", DEFAULT);
        if (!mode.isActive()) {
            throw DEFAULT.invalid(RefusalRule.ACTIVE_MODE, "search mode", message);
        }
    }
}
