package org.libprunus.document.rendering;

import java.util.OptionalInt;
import java.util.OptionalLong;
import org.libprunus.core.annotation.NotApi;

public final class MarkdownLimits {
    /** Default UTF-16 input budget for one parse. */
    @NotApi
    public static final int SOURCE_CHARACTERS = 65_536;

    /** Default cumulative UTF-16 input budget, including source parsed more than once. */
    static final long TOTAL_CHARACTERS = 1_048_576;

    /** Default depth for quote and list nesting before parsing and for inline nesting in the resulting tree. */
    @NotApi
    public static final int NESTING = 32;

    /** Default node budget for traversing and retaining one parsed tree, including its root. */
    static final long NODES = 262_144;

    /** Default per-table and cumulative cell budget accounting for rows padded to the header width. */
    @NotApi
    public static final int TABLE_CELLS = 262_144;

    /** Default parser depth for open block parsers and inline nesting. */
    @NotApi
    public static final int PARSER_NESTING = 512;

    /** Fixed list depth representable by Word numbering. */
    @NotApi
    public static final int LIST_DEPTH = 9;

    private static final int LIST_FRAMES = 2;
    private static final int LEAF_FRAME = 1;
    private static final int START_PROBE = 1;
    private static final int DEFAULT_ROOT_RESERVATION = 1;
    private static final int EXCESS_LEVEL = 1;
    private static final int TERMINAL_WRAPPER = 1;
    private static final long MAX_UTF8_BYTES_PER_UNIT = 3L;

    private final int maximumSourceCharacters;
    private final long maximumSourceBytes;
    private final long maximumTotalCharacters;
    private final int maximumNesting;
    private final long maximumNodes;
    private final long maximumTableCells;
    private final int maximumOpenBlockParsers;
    private final int maximumInlineNesting;
    private final int maximumOpenBlocks;

    private MarkdownLimits(Builder builder) {
        maximumSourceCharacters = builder.maximumSourceCharacters;
        maximumSourceBytes = builder.sourceBytesOverride.orElse(MAX_UTF8_BYTES_PER_UNIT * maximumSourceCharacters);
        maximumTotalCharacters = builder.maximumTotalCharacters;
        maximumNesting = builder.nestingOverride.orElse(builder.inheritedNesting);
        maximumNodes = builder.maximumNodes;
        maximumTableCells = builder.maximumTableCells;
        if (builder.nestingOverride.isEmpty()) {
            maximumOpenBlockParsers = PARSER_NESTING;
            maximumInlineNesting = PARSER_NESTING;
            maximumOpenBlocks = maximumOpenBlockParsers - START_PROBE - DEFAULT_ROOT_RESERVATION;
        } else {
            maximumOpenBlockParsers =
                    (int) Math.min(Integer.MAX_VALUE, (long) LIST_FRAMES * maximumNesting + LEAF_FRAME + START_PROBE);
            maximumInlineNesting =
                    (int) Math.min(Integer.MAX_VALUE, (long) maximumNesting + EXCESS_LEVEL + TERMINAL_WRAPPER);
            maximumOpenBlocks = maximumOpenBlockParsers - START_PROBE;
        }
    }

    @NotApi
    public int maximumOpenBlockParsers() {
        return maximumOpenBlockParsers;
    }

    @NotApi
    public int maximumInlineNesting() {
        return maximumInlineNesting;
    }

    @NotApi
    public int maximumOpenBlocks() {
        return maximumOpenBlocks;
    }

    public static Builder builder() {
        return new Builder();
    }

    @NotApi
    public static Builder inheritingNesting(int limit) {
        MarkdownRefusal.NESTING_LIMIT.checkNonnegative(limit);
        var builder = new Builder();
        builder.inheritedNesting = Math.min(limit, NESTING);
        return builder;
    }

    @NotApi
    public int maximumSourceCharacters() {
        return maximumSourceCharacters;
    }

    @NotApi
    public long maximumSourceBytes() {
        return maximumSourceBytes;
    }

    @NotApi
    public long maximumTotalCharacters() {
        return maximumTotalCharacters;
    }

    @NotApi
    public int maximumNesting() {
        return maximumNesting;
    }

    @NotApi
    public long maximumNodes() {
        return maximumNodes;
    }

    @NotApi
    public long maximumTableCells() {
        return maximumTableCells;
    }

    public static final class Builder {
        private int maximumSourceCharacters = SOURCE_CHARACTERS;
        private OptionalLong sourceBytesOverride = OptionalLong.empty();
        private long maximumTotalCharacters = TOTAL_CHARACTERS;
        private OptionalInt nestingOverride = OptionalInt.empty();
        private int inheritedNesting = NESTING;
        private long maximumNodes = NODES;
        private long maximumTableCells = TABLE_CELLS;

        private Builder() {}

        public Builder maximumSourceCharacters(int limit) {
            MarkdownRefusal.SOURCE_LIMIT.checkNonnegative(limit);
            maximumSourceCharacters = limit;
            return this;
        }

        /** Sets the UTF-8 byte allowance for a single Markdown input. */
        public Builder maximumSourceBytes(long limit) {
            MarkdownRefusal.SOURCE_LIMIT.checkNonnegative(limit);
            sourceBytesOverride = OptionalLong.of(limit);
            return this;
        }

        public Builder maximumTotalCharacters(long limit) {
            MarkdownRefusal.TOTAL_CHARACTERS.checkNonnegative(limit);
            maximumTotalCharacters = limit;
            return this;
        }

        public Builder maximumNesting(int limit) {
            MarkdownRefusal.NESTING_LIMIT.checkNonnegative(limit);
            nestingOverride = OptionalInt.of(limit);
            return this;
        }

        public Builder maximumNodes(long limit) {
            MarkdownRefusal.NODE_LIMIT.checkNonnegative(limit);
            maximumNodes = limit;
            return this;
        }

        public Builder maximumTableCells(long limit) {
            MarkdownRefusal.TABLE_LIMIT.checkNonnegative(limit);
            maximumTableCells = limit;
            return this;
        }

        public MarkdownLimits build() {
            return new MarkdownLimits(this);
        }
    }
}
