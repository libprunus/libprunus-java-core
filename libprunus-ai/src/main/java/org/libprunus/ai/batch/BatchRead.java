package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;

public final class BatchRead {

    private final AcceptedBatch batch;
    private final ReadCheckpoint checkpoint;
    private final ReadReservation reserved;

    private BatchRead(Builder builder) {
        batch = require(builder.batch, "batch", DEFAULT);
        var object = require(builder.object, "object", DEFAULT);
        checkpoint = require(builder.checkpoint, "checkpoint", DEFAULT);
        reserved = require(builder.reserved, "reserved", DEFAULT);
        var resultDeadline = require(builder.resultDeadline, "result deadline", DEFAULT);
        DEFAULT.requireCondition(
                !object.cleanupOnly()
                        && batch.creation().equals(object.original())
                        && (object.kind() == BatchObjectKind.RESULT || object.kind() == BatchObjectKind.ERROR),
                "batch read object",
                RefusalRule.BINDING,
                "Batch read object must be a result or error of the original batch");
        DEFAULT.requireCondition(
                object.equals(checkpoint.object()),
                "read checkpoint",
                RefusalRule.BINDING,
                "Read checkpoint must match the exact batch object");
        DEFAULT.requireCondition(
                resultDeadline.equals(batch.timing().resultDeadline()),
                "result deadline",
                RefusalRule.BINDING,
                "Result deadline must match the original acceptance");
    }

    public static Builder builder() {
        return new Builder();
    }

    public AcceptedBatch batch() {
        return batch;
    }

    public BatchObject object() {
        return checkpoint.object();
    }

    public ReadCheckpoint checkpoint() {
        return checkpoint;
    }

    public ReadReservation reserved() {
        return reserved;
    }

    public Instant resultDeadline() {
        return batch.timing().resultDeadline();
    }

    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable AcceptedBatch batch;
        private @Nullable BatchObject object;
        private @Nullable ReadCheckpoint checkpoint;
        private @Nullable ReadReservation reserved;
        private @Nullable Instant resultDeadline;

        private Builder() {}

        public Builder batch(AcceptedBatch value) {
            batch = require(value, "batch", DEFAULT);
            return this;
        }

        public Builder object(BatchObject value) {
            object = require(value, "object", DEFAULT);
            return this;
        }

        public Builder checkpoint(ReadCheckpoint value) {
            checkpoint = require(value, "checkpoint", DEFAULT);
            return this;
        }

        public Builder reserved(ReadReservation value) {
            reserved = require(value, "reserved", DEFAULT);
            return this;
        }

        public Builder resultDeadline(Instant value) {
            resultDeadline = require(value, "result deadline", DEFAULT);
            return this;
        }

        public BatchRead build() {
            lifecycle.consume(DEFAULT, "batch read");
            return new BatchRead(this);
        }
    }
}
