package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.Validation.COST;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;

public final class CostInput {

    private final PriceBasis pricing;
    private final PriceMatch match;
    private final Metering metering;
    private final boolean profileVerified;

    private CostInput(Builder builder) {
        pricing = BuilderLifecycle.require(builder.pricing, "pricing", DEFAULT);
        match = BuilderLifecycle.require(builder.match, "price match", DEFAULT);
        metering = BuilderLifecycle.require(builder.metering, "metering", DEFAULT);
        profileVerified = builder.profileVerified;
    }

    public static Builder builder() {
        return new Builder();
    }

    public PriceBasis pricing() {
        return pricing;
    }

    public PriceMatch match() {
        return match;
    }

    public Metering metering() {
        return metering;
    }

    public boolean profileVerified() {
        return profileVerified;
    }

    public static final class Builder {

        private @Nullable PriceBasis pricing;
        private @Nullable PriceMatch match;
        private @Nullable Metering metering;
        private boolean profileVerified;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();

        private Builder() {}

        public Builder pricing(PriceBasis value) {
            pricing = BuilderLifecycle.require(value, "pricing", COST);
            return this;
        }

        public Builder match(PriceMatch value) {
            match = BuilderLifecycle.require(value, "price match", COST);
            return this;
        }

        public Builder metering(Metering value) {
            metering = BuilderLifecycle.require(value, "metering", COST);
            return this;
        }

        public Builder profileVerified(boolean value) {
            profileVerified = value;
            return this;
        }

        public CostInput build() {
            lifecycle.consume(DEFAULT, "cost input");
            return new CostInput(this);
        }
    }
}
