package org.libprunus.document.template.mapping;

import org.libprunus.document.template.syntax.ValueCharacterLimits;

public final class MappingLimits {
    public static final MappingLimits DEFAULT = builder().build();
    public final int maximumDepth;
    public final int maximumNodes;
    public final int maximumMembersAndItems;
    public final int maximumNameCharacters;
    public final long maximumPositionComponents;
    public final int maximumFacts;
    public final int maximumIntents;
    public final int maximumSingleValueCharacters;
    public final long maximumTotalCharacters;

    private MappingLimits(Builder builder) {
        maximumDepth = builder.maximumDepth;
        maximumNodes = builder.maximumNodes;
        maximumMembersAndItems = builder.maximumMembersAndItems;
        maximumNameCharacters = builder.maximumNameCharacters;
        maximumPositionComponents = builder.maximumPositionComponents;
        maximumFacts = builder.maximumFacts;
        maximumIntents = builder.maximumIntents;
        maximumSingleValueCharacters = builder.maximumSingleValueCharacters;
        maximumTotalCharacters = builder.maximumTotalCharacters;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private int maximumDepth = 32;
        private int maximumNodes = 131_072;
        private int maximumMembersAndItems = 131_072;
        private int maximumNameCharacters = 256;
        private long maximumPositionComponents = 524_288;
        private int maximumFacts = 131_072;
        private int maximumIntents = 131_072;
        private int maximumSingleValueCharacters = ValueCharacterLimits.MAXIMUM_SINGLE_VALUE_CHARACTERS;
        private long maximumTotalCharacters = ValueCharacterLimits.MAXIMUM_TOTAL_CHARACTERS;

        private Builder() {}

        public Builder maximumDepth(int limit) {
            requireNonnegative(limit);
            maximumDepth = limit;
            return this;
        }

        public Builder maximumNodes(int limit) {
            requireNonnegative(limit);
            maximumNodes = limit;
            return this;
        }

        public Builder maximumMembersAndItems(int limit) {
            requireNonnegative(limit);
            maximumMembersAndItems = limit;
            return this;
        }

        public Builder maximumNameCharacters(int limit) {
            requireNonnegative(limit);
            maximumNameCharacters = limit;
            return this;
        }

        public Builder maximumPositionComponents(long limit) {
            requireNonnegative(limit);
            maximumPositionComponents = limit;
            return this;
        }

        public Builder maximumFacts(int limit) {
            requireNonnegative(limit);
            maximumFacts = limit;
            return this;
        }

        public Builder maximumIntents(int limit) {
            requireNonnegative(limit);
            maximumIntents = limit;
            return this;
        }

        public Builder maximumSingleValueCharacters(int limit) {
            requireNonnegative(limit);
            maximumSingleValueCharacters = limit;
            return this;
        }

        public Builder maximumTotalCharacters(long limit) {
            requireNonnegative(limit);
            maximumTotalCharacters = limit;
            return this;
        }

        private static void requireNonnegative(long limit) {
            if (limit < 0) throw new IllegalArgumentException("Limit must be nonnegative");
        }

        public MappingLimits build() {
            return new MappingLimits(this);
        }
    }
}
