package org.libprunus.ai.catalog;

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

public final class ResourceConstraints {

    private final List<ResourceLimit> limits;
    private final List<PhysicalResourceConstraint> physical;

    private ResourceConstraints(Builder builder) {
        List<ResourceLimit> limits = require(builder.limits, "limits", DEFAULT, PLURAL);
        requireItemCount(limits.size(), "resource limits", builder.bounds.items(), ITEM_COUNT);
        this.limits = DEFAULT.copyOf(limits, "resource limits");
        List<PhysicalResourceConstraint> physical = require(builder.physical, "physical", DEFAULT);
        requireItemCount(physical.size(), "physical resource constraints", builder.bounds.items(), ITEM_COUNT);
        this.physical = DEFAULT.copyOf(physical, "physical resource constraints");
    }

    public static Builder builder() {
        return builder(PROFILE);
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(requireBounds(bounds));
    }

    public List<ResourceLimit> limits() {
        return limits;
    }

    public List<PhysicalResourceConstraint> physical() {
        return physical;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof ResourceConstraints value
                && limits.equals(value.limits)
                && physical.equals(value.physical);
    }

    @Override
    public int hashCode() {
        return 31 * limits.hashCode() + physical.hashCode();
    }

    public static final class Builder {

        private final ConstructionBounds bounds;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable List<ResourceLimit> limits;
        private @Nullable List<PhysicalResourceConstraint> physical;

        private Builder(ConstructionBounds bounds) {
            this.bounds = bounds;
        }

        public Builder limits(List<ResourceLimit> value) {
            limits = require(value, "limits", DEFAULT, PLURAL);
            return this;
        }

        public Builder physical(List<PhysicalResourceConstraint> value) {
            physical = require(value, "physical", DEFAULT);
            return this;
        }

        public ResourceConstraints build() {
            lifecycle.consume(DEFAULT, "resource constraints");
            return new ResourceConstraints(this);
        }
    }
}
