package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.Validation.COST;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.MeteringRuleId;
import org.libprunus.ai.identity.ModelKey;
import org.libprunus.ai.identity.ModelRevision;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.identity.ProcessingId;
import org.libprunus.ai.identity.region.OriginalRegion;

public final class PriceMatch {

    private final ModelKey model;
    private final ModelRevision revision;
    private final Operation operation;
    private final ProcessingId processing;
    private final String region;
    private final MeteringRuleId rule;
    private final int hash;

    private PriceMatch(Builder builder) {
        model = BuilderLifecycle.require(builder.model, "model key", DEFAULT);
        revision = BuilderLifecycle.require(builder.revision, "revision", DEFAULT);
        operation = BuilderLifecycle.require(builder.operation, "operation", DEFAULT);
        processing = BuilderLifecycle.require(builder.processing, "processing", DEFAULT);
        region = BuilderLifecycle.require(builder.region, "region", DEFAULT);
        rule = BuilderLifecycle.require(builder.rule, "rule", DEFAULT);
        hash = Objects.hash(model, revision, operation, processing, region, rule);
    }

    public static Builder builder() {
        return builder(PROFILE);
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(requireBounds(bounds).regionLength());
    }

    public ModelKey model() {
        return model;
    }

    public ModelRevision revision() {
        return revision;
    }

    public Operation operation() {
        return operation;
    }

    public ProcessingId processing() {
        return processing;
    }

    public String region() {
        return region;
    }

    public MeteringRuleId rule() {
        return rule;
    }

    @Override
    public boolean equals(Object other) {
        return this == other
                || other instanceof PriceMatch match
                        && model.equals(match.model)
                        && revision.equals(match.revision)
                        && operation == match.operation
                        && processing.equals(match.processing)
                        && region.equals(match.region)
                        && rule.equals(match.rule);
    }

    @Override
    public int hashCode() {
        return hash;
    }

    public static final class Builder {

        private final int regionLength;
        private @Nullable ModelKey model;
        private @Nullable ModelRevision revision;
        private @Nullable Operation operation;
        private @Nullable ProcessingId processing;
        private @Nullable String region;
        private @Nullable MeteringRuleId rule;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();

        private Builder(int regionLength) {
            this.regionLength = regionLength;
        }

        public Builder model(ModelKey value) {
            model = BuilderLifecycle.require(value, "model key", COST);
            return this;
        }

        public Builder revision(ModelRevision value) {
            revision = BuilderLifecycle.require(value, "revision", COST);
            return this;
        }

        public Builder operation(Operation value) {
            operation = BuilderLifecycle.require(value, "operation", COST);
            return this;
        }

        public Builder processing(ProcessingId value) {
            processing = BuilderLifecycle.require(value, "processing", COST);
            return this;
        }

        public Builder region(String value) {
            region = OriginalRegion.requireValid(value, regionLength);
            return this;
        }

        public Builder rule(MeteringRuleId value) {
            rule = BuilderLifecycle.require(value, "rule", COST);
            return this;
        }

        public PriceMatch build() {
            lifecycle.consume(DEFAULT, "price match");
            return new PriceMatch(this);
        }
    }
}
