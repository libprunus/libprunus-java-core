package org.libprunus.file;

public final class FileInspectionLimits {
    private final long maximumExpandedBytes;
    private final int maximumMembers;
    private final int maximumDepth;
    private final int jsonMaximumDepth;
    private final int jsonMaximumNumberLength;
    private final int jsonMaximumStringLength;
    private final int jsonMaximumNameLength;

    private FileInspectionLimits(Builder builder) {
        if (builder.maximumExpandedBytes < 1
                || builder.maximumMembers < 1
                || builder.maximumDepth < 1
                || builder.jsonMaximumDepth < 1
                || builder.jsonMaximumNumberLength < 1
                || builder.jsonMaximumStringLength < 1
                || builder.jsonMaximumNameLength < 1) {
            throw new IllegalArgumentException("File inspection limits must be positive");
        }
        this.maximumExpandedBytes = builder.maximumExpandedBytes;
        this.maximumMembers = builder.maximumMembers;
        this.maximumDepth = builder.maximumDepth;
        this.jsonMaximumDepth = builder.jsonMaximumDepth;
        this.jsonMaximumNumberLength = builder.jsonMaximumNumberLength;
        this.jsonMaximumStringLength = builder.jsonMaximumStringLength;
        this.jsonMaximumNameLength = builder.jsonMaximumNameLength;
    }

    public static Builder builder() {
        return new Builder();
    }

    public long maximumExpandedBytes() {
        return maximumExpandedBytes;
    }

    public int maximumMembers() {
        return maximumMembers;
    }

    public int maximumDepth() {
        return maximumDepth;
    }

    public int jsonMaximumDepth() {
        return jsonMaximumDepth;
    }

    public int jsonMaximumNumberLength() {
        return jsonMaximumNumberLength;
    }

    public int jsonMaximumStringLength() {
        return jsonMaximumStringLength;
    }

    public int jsonMaximumNameLength() {
        return jsonMaximumNameLength;
    }

    public FileInspectionBudget newBudget() {
        return new FileInspectionBudget(maximumExpandedBytes, this);
    }

    public static final class Builder {
        private long maximumExpandedBytes;
        private int maximumMembers;
        private int maximumDepth;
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
