package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.Validation.OUTCOME;

import java.math.BigDecimal;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.decimal.DecimalValue;

public record RankedDocument(int index, BigDecimal score) {

    public RankedDocument {
        score = DecimalValue.canonical(BuilderLifecycle.require(score, "rank score", OUTCOME));
        OUTCOME.requireNonnegative(index, "rank index");
    }
}
