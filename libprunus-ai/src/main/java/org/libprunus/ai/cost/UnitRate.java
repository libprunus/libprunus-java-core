package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.Validation.COST;

import java.math.BigDecimal;
import org.libprunus.ai.construction.BuilderLifecycle;

public record UnitRate(BigDecimal amount, RateUnit unit) {
    public UnitRate {
        COST.requireNonnegative(amount, "rate amount", BigDecimal.ZERO);
        BuilderLifecycle.require(unit, "rate unit", COST);
    }
}
