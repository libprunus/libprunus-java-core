package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.schema.Strictness;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.json.JsonValue;
import org.libprunus.json.type.schema.JsonSchemas;
import org.libprunus.json.type.schema.RootSchema;

public final class FunctionTool {

    private final ToolReference reference;
    private final String description;
    private final Schema inputSchema;
    private final Schema outputSchema;
    private final Strictness strictness;
    private final FunctionTool.Annotations annotations;
    private final FunctionTool.Origin origin;

    private FunctionTool(Builder builder) {
        reference = require(builder.reference, "reference", DEFAULT);
        description = require(builder.description, "description", DEFAULT);
        inputSchema = require(builder.inputSchema, "input schema", DEFAULT);
        outputSchema = require(builder.outputSchema, "output schema", DEFAULT);
        strictness = require(builder.strictness, "strictness", DEFAULT);
        annotations = require(builder.annotations, "annotations", DEFAULT, PLURAL);
        origin = require(builder.origin, "origin", DEFAULT);
        RequestText.requireUtf8WireText(description, builder.descriptionUtf8Bytes);
    }

    public static Builder builder() {
        return new Builder(PROFILE.manifestUtf8Bytes());
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(requireBounds(bounds).manifestUtf8Bytes());
    }

    @NotApi
    public ToolReference reference() {
        return reference;
    }

    @NotApi
    public String description() {
        return description;
    }

    @NotApi
    public JsonValue inputSchema() {
        return inputSchema.projection();
    }

    @NotApi
    public JsonValue outputSchema() {
        return outputSchema.projection();
    }

    @NotApi
    public Optional<RootSchema> inputRoot() {
        return inputSchema.root();
    }

    @NotApi
    public Optional<RootSchema> outputRoot() {
        return outputSchema.root();
    }

    @NotApi
    public Strictness strictness() {
        return strictness;
    }

    @NotApi
    public FunctionTool.Annotations annotations() {
        return annotations;
    }

    public FunctionTool.Origin origin() {
        return origin;
    }

    @NotApi
    public String name() {
        return reference.name();
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof FunctionTool value
                && reference.equals(value.reference)
                && description.equals(value.description)
                && inputSchema.equals(value.inputSchema)
                && outputSchema.equals(value.outputSchema)
                && strictness.equals(value.strictness)
                && annotations.equals(value.annotations)
                && origin.equals(value.origin);
    }

    @Override
    public int hashCode() {
        int hash = reference.hashCode();
        hash = 31 * hash + description.hashCode();
        hash = 31 * hash + inputSchema.hashCode();
        hash = 31 * hash + outputSchema.hashCode();
        hash = 31 * hash + strictness.hashCode();
        hash = 31 * hash + annotations.hashCode();
        return 31 * hash + origin.hashCode();
    }

    private record Schema(JsonValue projection, Optional<RootSchema> root) {
        static Schema plain(JsonValue value) {
            return new Schema(value, Optional.empty());
        }

        static Schema compiled(RootSchema root) {
            require(root.plan(), "schema plan", DEFAULT);
            return new Schema(JsonSchemas.project(root), Optional.of(root));
        }

        // The source determines how arguments are checked. Plan instance identity is not part of the descriptor.
        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof Schema value
                    && root.isPresent() == value.root.isPresent()
                    && projection.equals(value.projection);
        }

        @Override
        public int hashCode() {
            return root.isPresent() ? ~projection.hashCode() : projection.hashCode();
        }
    }

    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable ToolReference reference;
        private @Nullable String description;
        private @Nullable Schema inputSchema;
        private @Nullable Schema outputSchema;
        private @Nullable Strictness strictness;
        private @Nullable Annotations annotations;
        private @Nullable Origin origin;
        private final int descriptionUtf8Bytes;

        private Builder(int descriptionUtf8Bytes) {
            this.descriptionUtf8Bytes = descriptionUtf8Bytes;
        }

        public Builder reference(ToolReference value) {
            reference = require(value, "reference", DEFAULT);
            return this;
        }

        public Builder description(String value) {
            description = require(value, "description", DEFAULT);
            return this;
        }

        public Builder inputSchema(JsonValue value) {
            inputSchema = Schema.plain(require(value, "input schema", DEFAULT));
            return this;
        }

        public Builder outputSchema(JsonValue value) {
            outputSchema = Schema.plain(require(value, "output schema", DEFAULT));
            return this;
        }

        public Builder inputs(RootSchema value) {
            inputSchema = Schema.compiled(require(value, "input schema", DEFAULT));
            return this;
        }

        public Builder outputs(RootSchema value) {
            outputSchema = Schema.compiled(require(value, "output schema", DEFAULT));
            return this;
        }

        public Builder strictness(Strictness value) {
            strictness = require(value, "strictness", DEFAULT);
            return this;
        }

        public Builder annotations(FunctionTool.Annotations value) {
            annotations = require(value, "annotations", DEFAULT, PLURAL);
            return this;
        }

        public Builder origin(FunctionTool.Origin value) {
            origin = require(value, "origin", DEFAULT);
            return this;
        }

        public FunctionTool build() {
            lifecycle.consume(DEFAULT, "function tool");
            return new FunctionTool(this);
        }
    }

    public enum Origin {
        BUNDLED,
        DEPLOYMENT
    }

    /** Tool hints supplied by the trusted registration host. */
    public static final class Annotations {

        private final boolean readOnlyHint;
        private final Optional<Boolean> destructiveHint;
        private final boolean openWorldHint;
        private final Optional<Boolean> idempotentHint;

        private Annotations(Builder builder) {
            readOnlyHint = require(builder.readOnlyHint, "read-only hint", DEFAULT);
            destructiveHint = builder.destructiveHint;
            openWorldHint = require(builder.openWorldHint, "open-world hint", DEFAULT);
            idempotentHint = builder.idempotentHint;
        }

        public static Builder builder() {
            return new Builder();
        }

        @NotApi
        public boolean readOnlyHint() {
            return readOnlyHint;
        }

        @NotApi
        public Optional<Boolean> destructiveHint() {
            return destructiveHint;
        }

        @NotApi
        public boolean openWorldHint() {
            return openWorldHint;
        }

        @NotApi
        public Optional<Boolean> idempotentHint() {
            return idempotentHint;
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof Annotations value
                    && readOnlyHint == value.readOnlyHint
                    && destructiveHint.equals(value.destructiveHint)
                    && openWorldHint == value.openWorldHint
                    && idempotentHint.equals(value.idempotentHint);
        }

        @Override
        public int hashCode() {
            int hash = Boolean.hashCode(readOnlyHint);
            hash = 31 * hash + destructiveHint.hashCode();
            hash = 31 * hash + Boolean.hashCode(openWorldHint);
            return 31 * hash + idempotentHint.hashCode();
        }

        public static final class Builder {

            private final BuilderLifecycle lifecycle = new BuilderLifecycle();
            private @Nullable Boolean readOnlyHint;
            private Optional<Boolean> destructiveHint = Optional.empty();
            private @Nullable Boolean openWorldHint;
            private Optional<Boolean> idempotentHint = Optional.empty();

            private Builder() {}

            public Builder readOnlyHint(boolean value) {
                readOnlyHint = value;
                return this;
            }

            public Builder destructiveHint(Boolean value) {
                destructiveHint = Optional.of(require(value, "destructive hint", DEFAULT));
                return this;
            }

            public Builder openWorldHint(boolean value) {
                openWorldHint = value;
                return this;
            }

            public Builder idempotentHint(Boolean value) {
                idempotentHint = Optional.of(require(value, "idempotent hint", DEFAULT));
                return this;
            }

            public Annotations build() {
                lifecycle.consume(DEFAULT, "function tool annotations");
                return new Annotations(this);
            }
        }
    }
}
