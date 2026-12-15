package org.libprunus.ai.usage;

import static org.libprunus.ai.construction.Validation.USAGE;

import java.math.BigInteger;
import org.libprunus.ai.construction.BuilderLifecycle;

/** Counts original observations before any derivation. */
public record QuantityCoverage(BigInteger reported, MissingQuantities missing) {
    public QuantityCoverage {
        USAGE.requireNonnegative(reported, "reported coverage", BigInteger.ZERO);
        BuilderLifecycle.require(missing, "missing coverage", USAGE);
    }
}
