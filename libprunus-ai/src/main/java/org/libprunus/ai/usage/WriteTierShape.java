package org.libprunus.ai.usage;

import static org.libprunus.ai.usage.Dimension.CACHE_WRITE;
import static org.libprunus.ai.usage.Dimension.CACHE_WRITE_FIVE_MINUTES;

import org.jspecify.annotations.Nullable;
import org.libprunus.core.annotation.NotApi;

public enum WriteTierShape {
    ABSENT,
    PARTIAL,
    COMPLETE,
    CONFLICT,
    INVALID_CONTAINER,
    NOT_APPLICABLE;

    @NotApi
    public @Nullable Dimension chargeDimension(Dimension dimension) {
        if (!dimension.isWriteTier()) {
            return dimension;
        }
        return switch (this) {
            case ABSENT -> dimension == CACHE_WRITE_FIVE_MINUTES ? CACHE_WRITE : null;
            case NOT_APPLICABLE -> null;
            case PARTIAL, COMPLETE, CONFLICT, INVALID_CONTAINER -> dimension;
        };
    }

    @NotApi
    public boolean withholdsTotalWrite() {
        return switch (this) {
            case PARTIAL, INVALID_CONTAINER -> true;
            case ABSENT, COMPLETE, CONFLICT, NOT_APPLICABLE -> false;
        };
    }

    @NotApi
    public @Nullable UsageIssue tierIssue() {
        return switch (this) {
            case CONFLICT -> UsageIssue.USAGE_PARTITION_CONFLICT;
            case INVALID_CONTAINER -> UsageIssue.WRITE_CONTAINER_INVALID;
            case ABSENT, PARTIAL, COMPLETE, NOT_APPLICABLE -> null;
        };
    }
}
