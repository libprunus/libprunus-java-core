package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.Validation.COST;

import org.libprunus.ai.construction.BuilderLifecycle;

public sealed interface PriceBasis permits PriceBasis.Pinned, PriceBasis.Missing {
    record Pinned(PriceVersion version) implements PriceBasis {
        public Pinned {
            BuilderLifecycle.require(version, "price version", COST);
        }
    }

    record Missing() implements PriceBasis {}
}
