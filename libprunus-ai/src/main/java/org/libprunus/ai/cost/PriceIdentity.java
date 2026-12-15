package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.Validation.COST;

import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.PriceVersionId;

public record PriceIdentity(CatalogId catalog, PriceVersionId version) {
    public PriceIdentity {
        BuilderLifecycle.require(catalog, "catalog", COST);
        BuilderLifecycle.require(version, "price version", COST);
    }
}
