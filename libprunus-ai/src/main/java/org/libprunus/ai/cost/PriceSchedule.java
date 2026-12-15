package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.COST;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.math.BigInteger;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;

public final class PriceSchedule {

    private final PriceMatch match;
    private final Optional<ContextRule> context;
    private final PricingTerms independent;
    private final Map<ContextBand, PricingTerms> bands;

    private PriceSchedule(Builder builder) {
        match = BuilderLifecycle.require(builder.match, "price match", DEFAULT);
        context = builder.context;
        independent = BuilderLifecycle.require(builder.independent, "independent pricing terms", DEFAULT, PLURAL);
        bands = builder.bands;
        validateBands();
    }

    public static Builder builder() {
        return new Builder();
    }

    public PriceMatch match() {
        return match;
    }

    public Optional<ContextRule> context() {
        return context;
    }

    public PricingTerms independent() {
        return independent;
    }

    public Map<ContextBand, PricingTerms> bands() {
        return bands;
    }

    private void validateBands() {
        if (context.isEmpty()) {
            if (!bands.isEmpty()) {
                throw RuleRefusal.refused(
                        RefusalRule.CONSTRAINT,
                        "context bands",
                        new IllegalArgumentException("Bands require a context rule"));
            }
            return;
        }
        ContextRule rule = context.orElseThrow();
        Set<ContextBand> thresholdBands = new HashSet<>();
        BigInteger previous = BigInteger.valueOf(-1);
        for (ContextThreshold threshold : rule.thresholds()) {
            if (!thresholdBands.add(threshold.band())
                    || threshold.maximumInclusive().compareTo(previous) <= 0) {
                throw RuleRefusal.refused(
                        RefusalRule.CONSTRAINT,
                        "context thresholds",
                        new IllegalArgumentException("Context thresholds must be increasing and unique by band"));
            }
            previous = threshold.maximumInclusive();
        }
        if (thresholdBands.isEmpty() || !thresholdBands.equals(bands.keySet())) {
            throw RuleRefusal.refused(
                    RefusalRule.CONSTRAINT,
                    "context bands",
                    new IllegalArgumentException("Every context band requires exactly one threshold and price"));
        }
        if (rule.missing() instanceof MissingContextBand.Fixed fixed && !bands.containsKey(fixed.band())) {
            throw RuleRefusal.refused(
                    RefusalRule.CONSTRAINT,
                    "missing context fallback",
                    new IllegalArgumentException("Missing context fallback requires a registered band"));
        }
        for (PricingTerms band : bands.values()) {
            ChargeDimensions.validateCombination(independent, band);
        }
    }

    public static final class Builder {

        private @Nullable PriceMatch match;
        private Optional<ContextRule> context = Optional.empty();
        private @Nullable PricingTerms independent;
        private Map<ContextBand, PricingTerms> bands = Map.of();
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();

        private Builder() {}

        public Builder match(PriceMatch value) {
            match = BuilderLifecycle.require(value, "price match", COST);
            return this;
        }

        public Builder context(ContextRule value) {
            context = Optional.of(BuilderLifecycle.require(value, "context", COST));
            return this;
        }

        public Builder independent(PricingTerms value) {
            independent = BuilderLifecycle.require(value, "independent pricing terms", COST, PLURAL);
            return this;
        }

        public Builder bands(Map<ContextBand, PricingTerms> value) {
            bands = Map.copyOf(BuilderLifecycle.require(value, "context bands", COST, PLURAL));
            return this;
        }

        public PriceSchedule build() {
            lifecycle.consume(DEFAULT, "price schedule");
            return new PriceSchedule(this);
        }
    }
}
