package org.libprunus.json;

import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonRefusal.Operation;
import org.libprunus.json.JsonRefusal.Rule;
import tools.jackson.core.StreamReadConstraints;

public record JsonLimits(long maxWrittenCodePoints, int maxContainerDepth) {

    @NotApi
    public static final int MAXIMUM_WRITTEN_CODE_POINTS = Bytes.MAXIMUM_SIZE / Utf8CodePoints.MAXIMUM_BYTES;

    private static final int MAXIMUM_UTF16_UNITS_PER_CODE_POINT = 2;
    static final int MAXIMUM_REPRESENTABLE_CODE_POINTS = Integer.MAX_VALUE / MAXIMUM_UTF16_UNITS_PER_CODE_POINT;

    public JsonLimits {
        requireWrittenCodePointLimit(maxWrittenCodePoints, Operation.LIMITS);
        if (maxContainerDepth < 0) {
            JsonRefusal.log(Rule.NESTING_DEPTH, Operation.LIMITS);
            throw new IllegalArgumentException("maxContainerDepth must be nonnegative");
        }
    }

    public JsonLimits(int maxContainerDepth) {
        this(MAXIMUM_WRITTEN_CODE_POINTS, maxContainerDepth);
    }

    public JsonLimits() {
        this(StreamReadConstraints.DEFAULT_MAX_DEPTH);
    }

    boolean permitsContainerAtDepth(int enclosingDepth) {
        return enclosingDepth < maxContainerDepth;
    }

    int jacksonNestingDepth() {
        return maxContainerDepth == Integer.MAX_VALUE ? maxContainerDepth : maxContainerDepth + 1;
    }

    int maximumUtf16Units() {
        return (int) maxWrittenCodePoints * MAXIMUM_UTF16_UNITS_PER_CODE_POINT;
    }

    static void requireWrittenCodePointLimit(long limit, Operation operation) {
        if (limit <= 0 || limit > MAXIMUM_REPRESENTABLE_CODE_POINTS) {
            JsonRefusal.log(Rule.TEXT_LENGTH, operation);
            throw new IllegalArgumentException("maxWrittenCodePoints out of range");
        }
    }
}
