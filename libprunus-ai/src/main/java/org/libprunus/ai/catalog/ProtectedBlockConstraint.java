package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;

public final class ProtectedBlockConstraint {

    private final ProtectedBlockKind kind;
    private final ProtocolBlockPosition position;
    private final Set<CapabilityScope> scopes;
    private final boolean required;
    private final Preservation content;
    private final Preservation signature;

    private ProtectedBlockConstraint(Builder builder) {
        kind = require(builder.kind, "kind", DEFAULT);
        position = require(builder.position, "position", DEFAULT);
        Set<CapabilityScope> scopes = require(builder.scopes, "scopes", DEFAULT, PLURAL);
        requireItemCount(scopes.size(), "protected block scopes", builder.bounds.items(), ITEM_COUNT);
        this.scopes = DEFAULT.copyOf(scopes, "protected block scopes");
        required = require(builder.required, "required", DEFAULT);
        content = require(builder.content, "content", DEFAULT);
        signature = require(builder.signature, "signature", DEFAULT);
    }

    public static Builder builder() {
        return builder(PROFILE);
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(requireBounds(bounds));
    }

    public ProtectedBlockKind kind() {
        return kind;
    }

    public ProtocolBlockPosition position() {
        return position;
    }

    public Set<CapabilityScope> scopes() {
        return scopes;
    }

    public boolean required() {
        return required;
    }

    public Preservation content() {
        return content;
    }

    public Preservation signature() {
        return signature;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof ProtectedBlockConstraint value
                && kind.equals(value.kind)
                && position.equals(value.position)
                && scopes.equals(value.scopes)
                && required == value.required
                && content.equals(value.content)
                && signature.equals(value.signature);
    }

    @Override
    public int hashCode() {
        int hash = kind.hashCode();
        hash = 31 * hash + position.hashCode();
        hash = 31 * hash + scopes.hashCode();
        hash = 31 * hash + Boolean.hashCode(required);
        hash = 31 * hash + content.hashCode();
        return 31 * hash + signature.hashCode();
    }

    public static final class Builder {

        private final ConstructionBounds bounds;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable ProtectedBlockKind kind;
        private @Nullable ProtocolBlockPosition position;
        private @Nullable Set<CapabilityScope> scopes;
        private @Nullable Boolean required;
        private @Nullable Preservation content;
        private @Nullable Preservation signature;

        private Builder(ConstructionBounds bounds) {
            this.bounds = bounds;
        }

        public Builder kind(ProtectedBlockKind value) {
            kind = require(value, "kind", DEFAULT);
            return this;
        }

        public Builder position(ProtocolBlockPosition value) {
            position = require(value, "position", DEFAULT);
            return this;
        }

        public Builder scopes(Set<CapabilityScope> value) {
            scopes = require(value, "scopes", DEFAULT, PLURAL);
            return this;
        }

        public Builder required(boolean value) {
            required = value;
            return this;
        }

        public Builder content(Preservation value) {
            content = require(value, "content", DEFAULT);
            return this;
        }

        public Builder signature(Preservation value) {
            signature = require(value, "signature", DEFAULT);
            return this;
        }

        public ProtectedBlockConstraint build() {
            lifecycle.consume(DEFAULT, "protected block constraint");
            return new ProtectedBlockConstraint(this);
        }
    }
}
