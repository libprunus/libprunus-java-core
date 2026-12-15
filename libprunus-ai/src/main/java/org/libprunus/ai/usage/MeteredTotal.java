package org.libprunus.ai.usage;

import static org.libprunus.ai.construction.Validation.USAGE;

import java.math.BigInteger;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;

/** Coverage counts original observations even when the sum uses derived quantities. */
public record MeteredTotal(Dimension dimension, BigInteger exactSum, QuantityCoverage coverage, QuantitySource source) {
    public MeteredTotal {
        BuilderLifecycle.require(dimension, "metered dimension", USAGE);
        USAGE.requireNonnegative(exactSum, "metered sum", BigInteger.ZERO);
        BuilderLifecycle.require(coverage, "original coverage", USAGE);
        BuilderLifecycle.require(source, "metered source", USAGE);
        if (source == QuantitySource.VERIFIED_ZERO && exactSum.signum() != 0) {
            throw RuleRefusal.refused(
                    RefusalRule.CONSTRAINT,
                    "verified zero sum",
                    new IllegalArgumentException("Verified zero must have a zero sum"));
        }
    }
}
