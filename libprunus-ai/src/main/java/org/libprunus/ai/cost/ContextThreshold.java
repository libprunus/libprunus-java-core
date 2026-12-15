package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.Validation.COST;

import java.math.BigInteger;
import org.libprunus.ai.construction.BuilderLifecycle;

public record ContextThreshold(ContextBand band, BigInteger maximumInclusive) {
    public ContextThreshold {
        BuilderLifecycle.require(band, "context band", COST);
        COST.requireNonnegative(maximumInclusive, "context threshold", BigInteger.ZERO);
    }
}
