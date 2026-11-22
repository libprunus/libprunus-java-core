package org.libprunus.document.word;

import org.libprunus.file.FileInspectionLimits;

public final class WordLimits {
    private final long maximumTemplateBytes;
    private final int maximumNesting;
    private final int maximumValueCharacters;
    private final int maximumItems;
    private final FileInspectionLimits inspectionLimits;

    private WordLimits(Builder builder) {
        if (builder.maximumTemplateBytes < 1
                || builder.maximumExpandedBytes < 1
                || builder.maximumPackageEntries < 1
                || builder.maximumNesting < 1
                || builder.maximumValueCharacters < 1
                || builder.maximumItems < 1) {
            throw new IllegalArgumentException("Word limits must be positive");
        }
        this.maximumTemplateBytes = builder.maximumTemplateBytes;
        this.maximumNesting = builder.maximumNesting;
        this.maximumValueCharacters = builder.maximumValueCharacters;
        this.maximumItems = builder.maximumItems;
        this.inspectionLimits = FileInspectionLimits.builder()
                .maximumExpandedBytes(builder.maximumExpandedBytes)
                .maximumMembers(builder.maximumPackageEntries)
                .maximumDepth(1)
                .jsonMaximumDepth(1)
                .jsonMaximumNumberLength(1)
                .jsonMaximumStringLength(1)
                .jsonMaximumNameLength(1)
                .build();
    }

    public static Builder builder() {
        return new Builder();
    }

    long maximumTemplateBytes() {
        return maximumTemplateBytes;
    }

    int maximumNesting() {
        return maximumNesting;
    }

    int maximumValueCharacters() {
        return maximumValueCharacters;
    }

    int maximumItems() {
        return maximumItems;
    }

    FileInspectionLimits inspectionLimits() {
        return inspectionLimits;
    }

    public static final class Builder {
        private long maximumTemplateBytes;
        private long maximumExpandedBytes;
        private int maximumPackageEntries;
        private int maximumNesting;
        private int maximumValueCharacters;
        private int maximumItems;

        private Builder() {}

        public Builder maximumTemplateBytes(long maximumTemplateBytes) {
            this.maximumTemplateBytes = maximumTemplateBytes;
            return this;
        }

        public Builder maximumExpandedBytes(long maximumExpandedBytes) {
            this.maximumExpandedBytes = maximumExpandedBytes;
            return this;
        }

        public Builder maximumPackageEntries(int maximumPackageEntries) {
            this.maximumPackageEntries = maximumPackageEntries;
            return this;
        }

        public Builder maximumNesting(int maximumNesting) {
            this.maximumNesting = maximumNesting;
            return this;
        }

        public Builder maximumValueCharacters(int maximumValueCharacters) {
            this.maximumValueCharacters = maximumValueCharacters;
            return this;
        }

        public Builder maximumItems(int maximumItems) {
            this.maximumItems = maximumItems;
            return this;
        }

        public WordLimits build() {
            return new WordLimits(this);
        }
    }
}
