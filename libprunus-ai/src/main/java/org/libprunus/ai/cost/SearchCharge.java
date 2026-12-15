package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.Validation.COST;

import java.util.Optional;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;

public record SearchCharge(
        QuantitySelection quantity,
        Optional<UnitRate> rate,
        SearchBillingUnit billingUnit,
        SearchConversionVersion conversion) {
    public SearchCharge {
        BuilderLifecycle.require(quantity, "search quantity", COST);
        BuilderLifecycle.require(rate, "search rate", COST);
        BuilderLifecycle.require(billingUnit, "search billing unit", COST);
        BuilderLifecycle.require(conversion, "search conversion", COST);
        if (quantity.dimension().isRateDimension()) {
            throw RuleRefusal.refused(
                    RefusalRule.CONSTRAINT,
                    "search quantity",
                    new IllegalArgumentException("A search charge needs the search quantity"));
        }
    }
}
