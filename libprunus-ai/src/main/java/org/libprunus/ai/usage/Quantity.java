package org.libprunus.ai.usage;

import static org.libprunus.ai.construction.ConstructionBounds.isNonnegative;
import static org.libprunus.ai.construction.Validation.USAGE;

import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;

public sealed interface Quantity permits Quantity.Reported, Quantity.Unreported, Quantity.NotApplicable {
    record Reported(long value, QuantitySource source) implements Quantity {
        public Reported {
            BuilderLifecycle.require(source, "quantity source", USAGE);
            if (!isNonnegative(value) || (source == QuantitySource.VERIFIED_ZERO && value != 0)) {
                throw RuleRefusal.refused(
                        RefusalRule.INVALID_INPUT,
                        "quantity source count",
                        new IllegalArgumentException("Invalid count for quantity source"));
            }
        }
    }

    /** A dimension with no trusted original count. */
    record Unreported() implements Quantity {}

    record NotApplicable() implements Quantity {}
}
