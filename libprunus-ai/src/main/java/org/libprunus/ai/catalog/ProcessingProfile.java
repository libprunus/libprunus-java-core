package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.ProcessingId;

public final class ProcessingProfile {

    private final ProcessingId id;
    private final CacheProfile cache;
    private final ResidencyPolicy residency;
    private final ResourceConstraints resources;
    private final Reconciliation reconciliation;

    private ProcessingProfile(Builder builder) {
        id = require(builder.id, "id", DEFAULT);
        cache = require(builder.cache, "cache", DEFAULT);
        residency = require(builder.residency, "residency", DEFAULT);
        resources = require(builder.resources, "resources", DEFAULT, PLURAL);
        reconciliation = require(builder.reconciliation, "reconciliation", DEFAULT);
    }

    public static Builder builder() {
        return new Builder();
    }

    public ProcessingId id() {
        return id;
    }

    public CacheProfile cache() {
        return cache;
    }

    public ResidencyPolicy residency() {
        return residency;
    }

    public ResourceConstraints resources() {
        return resources;
    }

    public Reconciliation reconciliation() {
        return reconciliation;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof ProcessingProfile value
                && id.equals(value.id)
                && cache.equals(value.cache)
                && residency.equals(value.residency)
                && resources.equals(value.resources)
                && reconciliation.equals(value.reconciliation);
    }

    @Override
    public int hashCode() {
        int hash = id.hashCode();
        hash = 31 * hash + cache.hashCode();
        hash = 31 * hash + residency.hashCode();
        hash = 31 * hash + resources.hashCode();
        return 31 * hash + reconciliation.hashCode();
    }

    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable ProcessingId id;
        private @Nullable CacheProfile cache;
        private @Nullable ResidencyPolicy residency;
        private @Nullable ResourceConstraints resources;
        private @Nullable Reconciliation reconciliation;

        private Builder() {}

        public Builder id(ProcessingId value) {
            id = require(value, "id", DEFAULT);
            return this;
        }

        public Builder cache(CacheProfile value) {
            cache = require(value, "cache", DEFAULT);
            return this;
        }

        public Builder residency(ResidencyPolicy value) {
            residency = require(value, "residency", DEFAULT);
            return this;
        }

        public Builder resources(ResourceConstraints value) {
            resources = require(value, "resources", DEFAULT, PLURAL);
            return this;
        }

        public Builder reconciliation(Reconciliation value) {
            reconciliation = require(value, "reconciliation", DEFAULT);
            return this;
        }

        public ProcessingProfile build() {
            lifecycle.consume(DEFAULT, "processing profile");
            return new ProcessingProfile(this);
        }
    }
}
