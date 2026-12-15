package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.Validation.COST;

import java.util.Optional;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;

public record Rate(QuantitySelection quantity, Optional<UnitRate> price, RateMode mode) {
    public Rate {
        BuilderLifecycle.require(quantity, "rate quantity", COST);
        BuilderLifecycle.require(price, "rate price", COST);
        BuilderLifecycle.require(mode, "rate mode", COST);
        if (!quantity.dimension().isRateDimension()) {
            throw RuleRefusal.refused(
                    RefusalRule.CONSTRAINT,
                    "rate dimension",
                    new IllegalArgumentException("A rate requires an ordinary rate dimension"));
        }
        if (mode == RateMode.INCLUDED && price.isPresent()) {
            throw RuleRefusal.refused(
                    RefusalRule.CONSTRAINT,
                    "included rate",
                    new IllegalArgumentException("An included rate cannot declare a price"));
        }
    }
}
