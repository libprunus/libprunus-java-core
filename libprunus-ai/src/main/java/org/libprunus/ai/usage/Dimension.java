package org.libprunus.ai.usage;

import org.libprunus.core.annotation.NotApi;

public enum Dimension {
    TOTAL_INPUT,
    ORDINARY_INPUT,
    CACHE_READ,
    CACHE_WRITE(WriteKind.TOTAL),
    CACHE_WRITE_FIVE_MINUTES(WriteKind.TIER),
    CACHE_WRITE_ONE_HOUR(WriteKind.TIER),
    OUTPUT,
    REASONING,
    SEARCH,
    SEARCH_BLOCKS,
    SEARCH_CONTENT_TOKENS;

    private final WriteKind writeKind;

    Dimension() {
        this(WriteKind.NONE);
    }

    Dimension(WriteKind writeKind) {
        this.writeKind = writeKind;
    }

    @NotApi
    public boolean isRateDimension() {
        return switch (this) {
            case TOTAL_INPUT,
                    ORDINARY_INPUT,
                    CACHE_READ,
                    CACHE_WRITE,
                    CACHE_WRITE_FIVE_MINUTES,
                    CACHE_WRITE_ONE_HOUR,
                    OUTPUT,
                    REASONING -> true;
            case SEARCH, SEARCH_BLOCKS, SEARCH_CONTENT_TOKENS -> false;
        };
    }

    @NotApi
    public boolean isWrite() {
        return writeKind != WriteKind.NONE;
    }

    @NotApi
    public boolean isWriteTier() {
        return writeKind == WriteKind.TIER;
    }

    private enum WriteKind {
        NONE,
        TOTAL,
        TIER
    }
}
