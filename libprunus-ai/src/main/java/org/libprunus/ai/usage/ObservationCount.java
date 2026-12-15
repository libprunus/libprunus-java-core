package org.libprunus.ai.usage;

import static org.libprunus.ai.construction.Validation.USAGE;

import java.math.BigInteger;

public record ObservationCount(BigInteger value) {
    public ObservationCount {
        USAGE.requireNonnegative(value, "observation count", BigInteger.ZERO);
    }
}
