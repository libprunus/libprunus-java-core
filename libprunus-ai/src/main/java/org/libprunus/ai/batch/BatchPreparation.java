package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.BatchId;
import org.libprunus.ai.identity.BatchStageId;

public final class BatchPreparation {

    private final BatchId id;
    private final BatchStageId stage;
    private final List<BatchInput> members;

    private BatchPreparation(Builder builder) {
        id = require(builder.id, "batch id", DEFAULT);
        stage = require(builder.stage, "batch stage id", DEFAULT);
        members = require(builder.members, "batch members", DEFAULT, PLURAL);
    }

    public static Builder builder() {
        return builder(PROFILE);
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(requireBounds(bounds));
    }

    BatchId id() {
        return id;
    }

    BatchStageId stage() {
        return stage;
    }

    List<BatchInput> members() {
        return members;
    }

    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private final ConstructionBounds bounds;
        private @Nullable BatchId id;
        private @Nullable BatchStageId stage;
        private @Nullable List<BatchInput> members;

        private Builder(ConstructionBounds bounds) {
            this.bounds = bounds;
        }

        public Builder id(BatchId value) {
            id = require(value, "batch id", DEFAULT);
            return this;
        }

        public Builder stage(BatchStageId value) {
            stage = require(value, "batch stage id", DEFAULT);
            return this;
        }

        public Builder members(List<BatchInput> value) {
            String subject = "batch members";
            List<BatchInput> supplied = require(value, subject, DEFAULT, PLURAL);
            int count = supplied.size();
            requireItemCount(count, subject, bounds.items(), ITEM_COUNT);
            DEFAULT.requireNonempty(count > 0, subject);
            members = DEFAULT.copyOf(supplied, subject);
            return this;
        }

        public BatchPreparation build() {
            lifecycle.consume(DEFAULT, "batch preparation");
            return new BatchPreparation(this);
        }
    }
}
