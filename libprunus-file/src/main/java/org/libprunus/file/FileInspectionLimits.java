package org.libprunus.file;

import org.libprunus.core.annotation.NotApi;

public final class FileInspectionLimits {
    @NotApi
    public static final int DEFAULT_OFFICE_XML_DEPTH = 128;

    private static final int DEFAULT_OFFICE_RELATIONSHIPS_PER_SOURCE = 8_192;
    private static final int DEFAULT_OFFICE_RELATIONSHIPS_PER_PACKAGE = 65_536;
    static final int DEFAULT_OFFICE_CONTENT_TYPE_ENTRIES = 16_384;

    private final long maximumExpandedBytes;
    private final int maximumMembers;
    private final int maximumDepth;
    private final int maximumOfficeXmlDepth;
    private final int maximumOfficeRelationshipsPerSource;
    private final int maximumOfficeRelationshipsPerPackage;
    private final int maximumOfficeContentTypeEntries;
    private final int jsonMaximumDepth;
    private final int jsonMaximumNumberLength;
    private final int jsonMaximumStringLength;
    private final int jsonMaximumNameLength;

    private FileInspectionLimits(Builder builder) {
        requirePositive(builder.maximumExpandedBytes, "maximumExpandedBytes");
        requirePositive(builder.maximumMembers, "maximumMembers");
        requirePositive(builder.maximumDepth, "maximumDepth");
        requirePositive(builder.jsonMaximumDepth, "jsonMaximumDepth");
        requirePositive(builder.jsonMaximumNumberLength, "jsonMaximumNumberLength");
        requirePositive(builder.jsonMaximumStringLength, "jsonMaximumStringLength");
        requirePositive(builder.jsonMaximumNameLength, "jsonMaximumNameLength");
        requirePositive(builder.maximumOfficeXmlDepth, "maximumOfficeXmlDepth");
        requirePositive(builder.maximumOfficeRelationshipsPerSource, "maximumOfficeRelationshipsPerSource");
        requirePositive(builder.maximumOfficeRelationshipsPerPackage, "maximumOfficeRelationshipsPerPackage");
        requirePositive(builder.maximumOfficeContentTypeEntries, "maximumOfficeContentTypeEntries");
        this.maximumExpandedBytes = builder.maximumExpandedBytes;
        this.maximumMembers = builder.maximumMembers;
        this.maximumDepth = builder.maximumDepth;
        this.maximumOfficeXmlDepth = builder.maximumOfficeXmlDepth;
        this.maximumOfficeRelationshipsPerSource = builder.maximumOfficeRelationshipsPerSource;
        this.maximumOfficeRelationshipsPerPackage = builder.maximumOfficeRelationshipsPerPackage;
        this.maximumOfficeContentTypeEntries = builder.maximumOfficeContentTypeEntries;
        this.jsonMaximumDepth = builder.jsonMaximumDepth;
        this.jsonMaximumNumberLength = builder.jsonMaximumNumberLength;
        this.jsonMaximumStringLength = builder.jsonMaximumStringLength;
        this.jsonMaximumNameLength = builder.jsonMaximumNameLength;
    }

    private static void requirePositive(long limit, String setting) {
        if (limit > 0) return;
        FileInspectionRefusalLog.invalidSetting(FileInspectionRefusalLog.Stage.LIMIT_SETTINGS, setting);
        throw new IllegalArgumentException("File inspection limits must be positive");
    }

    public static Builder builder() {
        return new Builder();
    }

    public long maximumExpandedBytes() {
        return maximumExpandedBytes;
    }

    int maximumMembers() {
        return maximumMembers;
    }

    int maximumDepth() {
        return maximumDepth;
    }

    @NotApi
    public int maximumOfficeXmlDepth() {
        return maximumOfficeXmlDepth;
    }

    int maximumOfficeRelationshipsPerSource() {
        return maximumOfficeRelationshipsPerSource;
    }

    int maximumOfficeRelationshipsPerPackage() {
        return maximumOfficeRelationshipsPerPackage;
    }

    int maximumOfficeContentTypeEntries() {
        return maximumOfficeContentTypeEntries;
    }

    int jsonMaximumDepth() {
        return jsonMaximumDepth;
    }

    int jsonMaximumNumberLength() {
        return jsonMaximumNumberLength;
    }

    int jsonMaximumStringLength() {
        return jsonMaximumStringLength;
    }

    int jsonMaximumNameLength() {
        return jsonMaximumNameLength;
    }

    public FileInspectionBudget newBudget(long maximumBytes) {
        return new FileInspectionBudget(maximumBytes, this);
    }

    public static final class Builder {
        private long maximumExpandedBytes;
        private int maximumMembers;
        private int maximumDepth;
        private int maximumOfficeXmlDepth = DEFAULT_OFFICE_XML_DEPTH;
        private int maximumOfficeRelationshipsPerSource = DEFAULT_OFFICE_RELATIONSHIPS_PER_SOURCE;
        private int maximumOfficeRelationshipsPerPackage = DEFAULT_OFFICE_RELATIONSHIPS_PER_PACKAGE;
        private int maximumOfficeContentTypeEntries = DEFAULT_OFFICE_CONTENT_TYPE_ENTRIES;
        private int jsonMaximumDepth;
        private int jsonMaximumNumberLength;
        private int jsonMaximumStringLength;
        private int jsonMaximumNameLength;

        private Builder() {}

        public Builder maximumExpandedBytes(long maximumExpandedBytes) {
            this.maximumExpandedBytes = maximumExpandedBytes;
            return this;
        }

        public Builder maximumMembers(int maximumMembers) {
            this.maximumMembers = maximumMembers;
            return this;
        }

        public Builder maximumDepth(int maximumDepth) {
            this.maximumDepth = maximumDepth;
            return this;
        }

        public Builder maximumOfficeXmlDepth(int maximumOfficeXmlDepth) {
            this.maximumOfficeXmlDepth = maximumOfficeXmlDepth;
            return this;
        }

        public Builder maximumOfficeRelationshipsPerSource(int maximumOfficeRelationshipsPerSource) {
            this.maximumOfficeRelationshipsPerSource = maximumOfficeRelationshipsPerSource;
            return this;
        }

        public Builder maximumOfficeRelationshipsPerPackage(int maximumOfficeRelationshipsPerPackage) {
            this.maximumOfficeRelationshipsPerPackage = maximumOfficeRelationshipsPerPackage;
            return this;
        }

        public Builder maximumOfficeContentTypeEntries(int maximumOfficeContentTypeEntries) {
            this.maximumOfficeContentTypeEntries = maximumOfficeContentTypeEntries;
            return this;
        }

        public Builder jsonMaximumDepth(int jsonMaximumDepth) {
            this.jsonMaximumDepth = jsonMaximumDepth;
            return this;
        }

        public Builder jsonMaximumNumberLength(int jsonMaximumNumberLength) {
            this.jsonMaximumNumberLength = jsonMaximumNumberLength;
            return this;
        }

        public Builder jsonMaximumStringLength(int jsonMaximumStringLength) {
            this.jsonMaximumStringLength = jsonMaximumStringLength;
            return this;
        }

        public Builder jsonMaximumNameLength(int jsonMaximumNameLength) {
            this.jsonMaximumNameLength = jsonMaximumNameLength;
            return this;
        }

        public FileInspectionLimits build() {
            return new FileInspectionLimits(this);
        }
    }
}
