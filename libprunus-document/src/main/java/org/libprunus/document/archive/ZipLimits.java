package org.libprunus.document.archive;

import org.libprunus.document.DocumentRefusal.ArchiveStage;

public final class ZipLimits {
    private final int maximumMembers;
    private final long maximumInputBytes;
    private final long maximumOutputBytes;

    private ZipLimits(Builder builder) {
        requireNonnegative(builder.maximumMembers, ZipRefusal.MEMBER_LIMIT);
        requireNonnegative(builder.maximumInputBytes, ZipRefusal.INPUT_LIMIT);
        requireNonnegative(builder.maximumOutputBytes, ZipRefusal.OUTPUT_LIMIT);
        maximumOutputBytes = builder.maximumOutputBytes;
        maximumMembers = builder.maximumMembers;
        maximumInputBytes = builder.maximumInputBytes;
    }

    static void requireNonnegative(long limit, ZipRefusal rule) {
        if (limit < 0) {
            rule.log(ArchiveStage.CONFIGURE);
            throw new IllegalArgumentException("ZIP limits must be explicitly set and nonnegative");
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    int maximumMembers() {
        return maximumMembers;
    }

    long maximumInputBytes() {
        return maximumInputBytes;
    }

    long maximumOutputBytes() {
        return maximumOutputBytes;
    }

    public static final class Builder {
        private long maximumOutputBytes = Long.MAX_VALUE;

        private int maximumMembers = -1;
        private long maximumInputBytes = -1;

        private Builder() {}

        public Builder maximumMembers(int maximumMembers) {
            this.maximumMembers = maximumMembers;
            return this;
        }

        public Builder maximumInputBytes(long maximumInputBytes) {
            this.maximumInputBytes = maximumInputBytes;
            return this;
        }

        public Builder maximumOutputBytes(long limit) {
            maximumOutputBytes = limit;
            return this;
        }

        public ZipLimits build() {
            return new ZipLimits(this);
        }
    }
}
