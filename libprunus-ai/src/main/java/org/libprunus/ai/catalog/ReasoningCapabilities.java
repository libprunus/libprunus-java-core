package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.reasoning.ReasoningEffort;

public final class ReasoningCapabilities {

    private final Set<ReasoningEffort> efforts;
    private final boolean mayOmit;
    private final boolean summaries;
    private final List<ProtectedBlockConstraint> protectedBlocks;

    private ReasoningCapabilities(Builder builder) {
        efforts = DEFAULT.copyOf(require(builder.efforts, "efforts", DEFAULT, PLURAL), "efforts");
        mayOmit = require(builder.mayOmit, "may omit", DEFAULT);
        summaries = require(builder.summaries, "summaries", DEFAULT, PLURAL);
        List<ProtectedBlockConstraint> protectedBlocks =
                require(builder.protectedBlocks, "protected blocks", DEFAULT, PLURAL);
        requireItemCount(protectedBlocks.size(), "protected blocks", builder.bounds.items(), ITEM_COUNT);
        this.protectedBlocks = DEFAULT.copyOf(protectedBlocks, "protected blocks");
    }

    public static Builder builder() {
        return builder(PROFILE);
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(requireBounds(bounds));
    }

    public Set<ReasoningEffort> efforts() {
        return efforts;
    }

    public boolean mayOmit() {
        return mayOmit;
    }

    public boolean summaries() {
        return summaries;
    }

    public List<ProtectedBlockConstraint> protectedBlocks() {
        return protectedBlocks;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof ReasoningCapabilities value
                && efforts.equals(value.efforts)
                && mayOmit == value.mayOmit
                && summaries == value.summaries
                && protectedBlocks.equals(value.protectedBlocks);
    }

    @Override
    public int hashCode() {
        int hash = efforts.hashCode();
        hash = 31 * hash + Boolean.hashCode(mayOmit);
        hash = 31 * hash + Boolean.hashCode(summaries);
        return 31 * hash + protectedBlocks.hashCode();
    }

    public static final class Builder {

        private final ConstructionBounds bounds;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable Set<ReasoningEffort> efforts;
        private @Nullable Boolean mayOmit;
        private @Nullable Boolean summaries;
        private @Nullable List<ProtectedBlockConstraint> protectedBlocks;

        private Builder(ConstructionBounds bounds) {
            this.bounds = bounds;
        }

        public Builder efforts(Set<ReasoningEffort> value) {
            efforts = require(value, "efforts", DEFAULT, PLURAL);
            return this;
        }

        public Builder mayOmit(boolean value) {
            mayOmit = value;
            return this;
        }

        public Builder summaries(boolean value) {
            summaries = value;
            return this;
        }

        public Builder protectedBlocks(List<ProtectedBlockConstraint> value) {
            protectedBlocks = require(value, "protected blocks", DEFAULT, PLURAL);
            return this;
        }

        public ReasoningCapabilities build() {
            lifecycle.consume(DEFAULT, "reasoning capabilities");
            return new ReasoningCapabilities(this);
        }
    }
}
