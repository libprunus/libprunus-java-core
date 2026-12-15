package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.schema.Strictness;

public final class ToolOutputCapabilities {

    private final Set<ToolCount> tools;
    private final Set<AnswerKind> answers;
    private final Set<Strictness> strictness;
    private final Set<SchemaFeature> schema;
    private final Set<MediaKind> media;

    private ToolOutputCapabilities(Builder builder) {
        tools = DEFAULT.copyOf(require(builder.tools, "tools", DEFAULT, PLURAL), "tools");
        answers = DEFAULT.copyOf(require(builder.answers, "answers", DEFAULT, PLURAL), "answers");
        strictness = DEFAULT.copyOf(require(builder.strictness, "strictness", DEFAULT), "strictness");
        schema = DEFAULT.copyOf(require(builder.schema, "schema", DEFAULT), "schema");
        media = DEFAULT.copyOf(require(builder.media, "media", DEFAULT), "media");
    }

    public static Builder builder() {
        return new Builder();
    }

    public Set<ToolCount> tools() {
        return tools;
    }

    public Set<AnswerKind> answers() {
        return answers;
    }

    public Set<Strictness> strictness() {
        return strictness;
    }

    public Set<SchemaFeature> schema() {
        return schema;
    }

    public Set<MediaKind> media() {
        return media;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof ToolOutputCapabilities value
                && tools.equals(value.tools)
                && answers.equals(value.answers)
                && strictness.equals(value.strictness)
                && schema.equals(value.schema)
                && media.equals(value.media);
    }

    @Override
    public int hashCode() {
        int hash = tools.hashCode();
        hash = 31 * hash + answers.hashCode();
        hash = 31 * hash + strictness.hashCode();
        hash = 31 * hash + schema.hashCode();
        return 31 * hash + media.hashCode();
    }

    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable Set<ToolCount> tools;
        private @Nullable Set<AnswerKind> answers;
        private @Nullable Set<Strictness> strictness;
        private @Nullable Set<SchemaFeature> schema;
        private @Nullable Set<MediaKind> media;

        private Builder() {}

        public Builder tools(Set<ToolCount> value) {
            tools = require(value, "tools", DEFAULT, PLURAL);
            return this;
        }

        public Builder answers(Set<AnswerKind> value) {
            answers = require(value, "answers", DEFAULT, PLURAL);
            return this;
        }

        public Builder strictness(Set<Strictness> value) {
            strictness = require(value, "strictness", DEFAULT);
            return this;
        }

        public Builder schema(Set<SchemaFeature> value) {
            schema = require(value, "schema", DEFAULT);
            return this;
        }

        public Builder media(Set<MediaKind> value) {
            media = require(value, "media", DEFAULT);
            return this;
        }

        public ToolOutputCapabilities build() {
            lifecycle.consume(DEFAULT, "tool output capabilities");
            return new ToolOutputCapabilities(this);
        }
    }
}
