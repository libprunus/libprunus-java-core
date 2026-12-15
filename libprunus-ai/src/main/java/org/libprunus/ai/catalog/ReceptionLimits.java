package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.isNonnegative;
import static org.libprunus.ai.construction.ConstructionBounds.isPositive;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Duration;
import java.util.OptionalInt;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.diagnostic.DurationBounds;
import org.libprunus.ai.construction.diagnostic.DurationBounds.DurationDiagnostic;
import org.libprunus.ai.construction.diagnostic.DurationBounds.DurationMinimum;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.bytes.Bytes;

public final class ReceptionLimits {

    private static final String INVALID_LIMIT = "Reception size or shape limit is out of range";
    private static final DurationDiagnostic BODY_IDLE_BOUNDS = DurationDiagnostic.forField("Body idle duration");

    private static final int DEFAULT_RECORD_BYTES = 8_388_608;
    private static final int DEFAULT_HEADER_COUNT = 100;
    private static final int DEFAULT_HEADER_BYTES = 32_768;
    private static final int RESPONSE_TEXT_FIELDS = 2;
    private static final int MAXIMUM_ESCAPED_BYTES_PER_CODE_POINT = 12;
    private static final int RESPONSE_ENVELOPE_BYTES = 65_536;
    private static final long DEFAULT_RESPONSE_BYTES =
            (long) RESPONSE_TEXT_FIELDS * DEFAULT_RECORD_BYTES * MAXIMUM_ESCAPED_BYTES_PER_CODE_POINT
                    + RESPONSE_ENVELOPE_BYTES;
    private static final int DEFAULT_JSON_DEPTH = 1_000;
    private static final Duration DEFAULT_BODY_IDLE = Duration.ofSeconds(10);

    private final long wireBytes;
    private final long decodedBytes;
    private final int records;
    private final int headerCount;
    private final int headerBytes;
    private final int recordBytes;
    private final int jsonDepth;
    private final int observationBytes;
    private final Duration bodyIdle;

    private ReceptionLimits(Builder builder) {
        wireBytes = builder.wireBytes;
        decodedBytes = builder.decodedBytes;
        records = builder.records;
        headerCount = builder.headerCount;
        headerBytes = builder.headerBytes;
        recordBytes = builder.recordBytes;
        jsonDepth = builder.jsonDepth.orElse(DEFAULT_JSON_DEPTH);
        observationBytes = builder.observationBytes;
        bodyIdle = builder.bodyIdle;
        DEFAULT.requireCondition(isPositive(wireBytes), "wire bytes", RefusalRule.RANGE, INVALID_LIMIT);
        DEFAULT.requireCondition(isPositive(decodedBytes), "decoded bytes", RefusalRule.RANGE, INVALID_LIMIT);
        DEFAULT.requireCondition(isPositive(records), "record count", RefusalRule.RANGE, INVALID_LIMIT);
        DEFAULT.requireCondition(isPositive(headerCount), "header count", RefusalRule.RANGE, INVALID_LIMIT);
        DEFAULT.requireCondition(isPositive(headerBytes), "header bytes", RefusalRule.RANGE, INVALID_LIMIT);
        DEFAULT.requireCondition(
                isPositive(recordBytes) && recordBytes <= builder.maximumFrozenBytes,
                "record bytes",
                RefusalRule.RANGE,
                INVALID_LIMIT);
        DEFAULT.requireCondition(isNonnegative(jsonDepth), "json depth", RefusalRule.RANGE, INVALID_LIMIT);
        DEFAULT.requireCondition(
                isNonnegative(observationBytes), "observation bytes", RefusalRule.RANGE, INVALID_LIMIT);
        DurationBounds.requireDurationInNanos(bodyIdle, "body idle", DurationMinimum.POSITIVE, BODY_IDLE_BOUNDS);
    }

    public static Builder builder() {
        return builder(Bytes.MAXIMUM_SIZE);
    }

    public static Builder builder(int maximumFrozenBytes) {
        DEFAULT.requirePositive(maximumFrozenBytes, "frozen byte budget");
        return new Builder(maximumFrozenBytes);
    }

    public long wireBytes() {
        return wireBytes;
    }

    public long decodedBytes() {
        return decodedBytes;
    }

    public int records() {
        return records;
    }

    public int headerCount() {
        return headerCount;
    }

    public int headerBytes() {
        return headerBytes;
    }

    public int recordBytes() {
        return recordBytes;
    }

    public int jsonDepth() {
        return jsonDepth;
    }

    public int observationBytes() {
        return observationBytes;
    }

    public Duration bodyIdle() {
        return bodyIdle;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof ReceptionLimits value
                && wireBytes == value.wireBytes
                && decodedBytes == value.decodedBytes
                && records == value.records
                && headerCount == value.headerCount
                && headerBytes == value.headerBytes
                && recordBytes == value.recordBytes
                && jsonDepth == value.jsonDepth
                && observationBytes == value.observationBytes
                && bodyIdle.equals(value.bodyIdle);
    }

    @Override
    public int hashCode() {
        int hash = Long.hashCode(wireBytes);
        hash = 31 * hash + Long.hashCode(decodedBytes);
        hash = 31 * hash + records;
        hash = 31 * hash + headerCount;
        hash = 31 * hash + headerBytes;
        hash = 31 * hash + recordBytes;
        hash = 31 * hash + jsonDepth;
        hash = 31 * hash + observationBytes;
        return 31 * hash + bodyIdle.hashCode();
    }

    public static final class Builder {

        private final int maximumFrozenBytes;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private long wireBytes = DEFAULT_RESPONSE_BYTES;
        private long decodedBytes = DEFAULT_RESPONSE_BYTES;
        private static final int DEFAULT_RECORD_COUNT = 1_024;
        private static final int DEFAULT_OBSERVATION_BYTES = 16_384;

        private int records = DEFAULT_RECORD_COUNT;
        private int headerCount = DEFAULT_HEADER_COUNT;
        private int headerBytes = DEFAULT_HEADER_BYTES;
        private int recordBytes;
        private OptionalInt jsonDepth = OptionalInt.empty();
        private int observationBytes = DEFAULT_OBSERVATION_BYTES;
        private Duration bodyIdle = DEFAULT_BODY_IDLE;

        private Builder(int maximumFrozenBytes) {
            this.maximumFrozenBytes = maximumFrozenBytes;
            recordBytes = Math.min(DEFAULT_RECORD_BYTES, maximumFrozenBytes);
        }

        public Builder wireBytes(long value) {
            wireBytes = value;
            return this;
        }

        public Builder decodedBytes(long value) {
            decodedBytes = value;
            return this;
        }

        public Builder records(int value) {
            records = value;
            return this;
        }

        public Builder headerCount(int value) {
            headerCount = value;
            return this;
        }

        public Builder headerBytes(int value) {
            headerBytes = value;
            return this;
        }

        public Builder recordBytes(int value) {
            recordBytes = value;
            return this;
        }

        public Builder jsonDepth(int value) {
            jsonDepth = OptionalInt.of(value);
            return this;
        }

        public Builder observationBytes(int value) {
            observationBytes = value;
            return this;
        }

        public Builder bodyIdle(Duration value) {
            bodyIdle = require(value, "body idle", DEFAULT, "Body idle is required");
            return this;
        }

        public ReceptionLimits build() {
            lifecycle.consume(DEFAULT, "reception limits");
            return new ReceptionLimits(this);
        }
    }
}
