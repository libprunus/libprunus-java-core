package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.core.annotation.NotApi;

public final class Generation implements ModelInput {

    private final VersionedText instruction;
    private final List<NamedValue> versionContext;
    private final List<InlineMedia> media;
    private final Optional<RunInstructions> runInstructions;
    private final List<NamedValue> shared;
    private final List<NamedValue> turn;
    private final CommittedHistory history;
    private final AnswerFormat format;
    private final ToolOffer tools;
    private final SearchRequest search;
    private final ReasoningRequest reasoning;
    private final int maximumOutputTokens;

    private Generation(Builder builder) {
        instruction = require(builder.instruction, "instruction", DEFAULT);
        versionContext = boundedCopy(builder.versionContext, "version context", builder.bounds);
        media = boundedCopy(builder.media, "media", builder.bounds);
        runInstructions = builder.runInstructions;
        shared = boundedCopy(builder.shared, "shared", builder.bounds);
        turn = boundedCopy(builder.turn, "turn", builder.bounds);
        history = require(builder.history, "history", DEFAULT);
        format = require(builder.format, "format", DEFAULT);
        tools = require(builder.tools, "tools", DEFAULT, PLURAL);
        search = require(builder.search, "search", DEFAULT);
        reasoning = require(builder.reasoning, "reasoning", DEFAULT);
        maximumOutputTokens = builder.maximumOutputTokens;
        DEFAULT.requirePositive(maximumOutputTokens, "maximum output tokens");
    }

    private static <T> List<T> boundedCopy(@Nullable List<T> values, String subject, ConstructionBounds bounds) {
        var supplied = require(values, subject, DEFAULT);
        requireItemCount(supplied.size(), subject, bounds.items(), ITEM_COUNT);
        return DEFAULT.copyOf(supplied, subject);
    }

    public static Builder builder() {
        return builder(PROFILE);
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(requireBounds(bounds));
    }

    @NotApi
    public VersionedText instruction() {
        return instruction;
    }

    @NotApi
    public List<NamedValue> versionContext() {
        return versionContext;
    }

    @NotApi
    public List<InlineMedia> media() {
        return media;
    }

    @NotApi
    public Optional<RunInstructions> runInstructions() {
        return runInstructions;
    }

    @NotApi
    public List<NamedValue> shared() {
        return shared;
    }

    @NotApi
    public List<NamedValue> turn() {
        return turn;
    }

    @NotApi
    public CommittedHistory history() {
        return history;
    }

    @NotApi
    public AnswerFormat format() {
        return format;
    }

    @NotApi
    public ToolOffer tools() {
        return tools;
    }

    @NotApi
    public SearchRequest search() {
        return search;
    }

    @NotApi
    public ReasoningRequest reasoning() {
        return reasoning;
    }

    @NotApi
    public int maximumOutputTokens() {
        return maximumOutputTokens;
    }

    public static final class Builder {

        private final ConstructionBounds bounds;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable VersionedText instruction;
        private @Nullable List<NamedValue> versionContext;
        private @Nullable List<InlineMedia> media;
        private Optional<RunInstructions> runInstructions = Optional.empty();
        private @Nullable List<NamedValue> shared;
        private @Nullable List<NamedValue> turn;
        private @Nullable CommittedHistory history;
        private @Nullable AnswerFormat format;
        private @Nullable ToolOffer tools;
        private @Nullable SearchRequest search;
        private @Nullable ReasoningRequest reasoning;
        private int maximumOutputTokens;

        private Builder(ConstructionBounds bounds) {
            this.bounds = bounds;
        }

        public Builder instruction(VersionedText value) {
            instruction = require(value, "instruction", DEFAULT);
            return this;
        }

        public Builder versionContext(List<NamedValue> value) {
            versionContext = require(value, "version context", DEFAULT);
            return this;
        }

        public Builder media(List<InlineMedia> value) {
            media = require(value, "media", DEFAULT);
            return this;
        }

        public Builder runInstructions(RunInstructions value) {
            runInstructions = Optional.of(require(value, "run instructions", DEFAULT, PLURAL));
            return this;
        }

        public Builder shared(List<NamedValue> value) {
            shared = require(value, "shared", DEFAULT);
            return this;
        }

        public Builder turn(List<NamedValue> value) {
            turn = require(value, "turn", DEFAULT);
            return this;
        }

        public Builder history(CommittedHistory value) {
            history = require(value, "history", DEFAULT);
            return this;
        }

        public Builder format(AnswerFormat value) {
            format = require(value, "format", DEFAULT);
            return this;
        }

        public Builder tools(ToolOffer value) {
            tools = require(value, "tools", DEFAULT, PLURAL);
            return this;
        }

        public Builder search(SearchRequest value) {
            search = require(value, "search", DEFAULT);
            return this;
        }

        public Builder reasoning(ReasoningRequest value) {
            reasoning = require(value, "reasoning", DEFAULT);
            return this;
        }

        public Builder maximumOutputTokens(int value) {
            maximumOutputTokens = value;
            return this;
        }

        public Generation build() {
            lifecycle.consume(DEFAULT, "generation");
            return new Generation(this);
        }
    }
}
