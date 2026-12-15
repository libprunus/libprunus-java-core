package org.libprunus.ai.client;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.request.CommittedHistory;
import org.libprunus.ai.request.ToolResult;

public final class HistoryCommitRequest {
    final CommittedHistory prior;
    final FrozenCall call;
    final CallResult result;
    final List<ToolResult> tools;

    private HistoryCommitRequest(Builder builder) {
        prior = require(builder.prior, "prior history", DEFAULT);
        call = require(builder.call, "frozen call", DEFAULT);
        result = require(builder.result, "call result", DEFAULT);
        tools = builder.tools;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable CommittedHistory prior;
        private @Nullable FrozenCall call;
        private @Nullable CallResult result;
        private List<ToolResult> tools = List.of();

        private Builder() {}

        public Builder prior(CommittedHistory value) {
            prior = require(value, "prior history", DEFAULT);
            return this;
        }

        public Builder call(FrozenCall value) {
            call = require(value, "frozen call", DEFAULT);
            return this;
        }

        public Builder result(CallResult value) {
            result = require(value, "call result", DEFAULT);
            return this;
        }

        public Builder toolResults(List<ToolResult> values) {
            requireItemCount(
                    require(values, "tool results", DEFAULT).size(), "tool results", PROFILE.items(), ITEM_COUNT);
            tools = DEFAULT.copyOf(values, "tool results");
            return this;
        }

        public HistoryCommitRequest build() {
            lifecycle.consume(DEFAULT, "history commit");
            return new HistoryCommitRequest(this);
        }
    }
}
