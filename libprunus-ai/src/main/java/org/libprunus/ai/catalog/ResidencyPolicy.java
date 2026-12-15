package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.EndpointId;
import org.libprunus.ai.identity.ProcessingId;

public final class ResidencyPolicy {

    private final EndpointId endpoint;
    private final ProcessingId processing;
    private final RegionCoverage processingRegions;
    private final RegionCoverage retentionRegions;

    private ResidencyPolicy(Builder builder) {
        endpoint = require(builder.endpoint, "endpoint", DEFAULT);
        processing = require(builder.processing, "processing", DEFAULT);
        processingRegions = require(builder.processingRegions, "processing regions", DEFAULT, PLURAL);
        retentionRegions = require(builder.retentionRegions, "retention regions", DEFAULT, PLURAL);
    }

    public static Builder builder() {
        return new Builder();
    }

    public EndpointId endpoint() {
        return endpoint;
    }

    public ProcessingId processing() {
        return processing;
    }

    public RegionCoverage processingRegions() {
        return processingRegions;
    }

    public RegionCoverage retentionRegions() {
        return retentionRegions;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof ResidencyPolicy value
                && endpoint.equals(value.endpoint)
                && processing.equals(value.processing)
                && processingRegions.equals(value.processingRegions)
                && retentionRegions.equals(value.retentionRegions);
    }

    @Override
    public int hashCode() {
        int hash = endpoint.hashCode();
        hash = 31 * hash + processing.hashCode();
        hash = 31 * hash + processingRegions.hashCode();
        return 31 * hash + retentionRegions.hashCode();
    }

    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable EndpointId endpoint;
        private @Nullable ProcessingId processing;
        private @Nullable RegionCoverage processingRegions;
        private @Nullable RegionCoverage retentionRegions;

        private Builder() {}

        public Builder endpoint(EndpointId value) {
            endpoint = require(value, "endpoint", DEFAULT);
            return this;
        }

        public Builder processing(ProcessingId value) {
            processing = require(value, "processing", DEFAULT);
            return this;
        }

        public Builder processingRegions(RegionCoverage value) {
            processingRegions = require(value, "processing regions", DEFAULT, PLURAL);
            return this;
        }

        public Builder retentionRegions(RegionCoverage value) {
            retentionRegions = require(value, "retention regions", DEFAULT, PLURAL);
            return this;
        }

        public ResidencyPolicy build() {
            lifecycle.consume(DEFAULT, "residency policy");
            return new ResidencyPolicy(this);
        }
    }
}
