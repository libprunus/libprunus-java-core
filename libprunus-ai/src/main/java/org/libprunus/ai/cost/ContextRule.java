package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.COST;

import java.util.List;
import org.libprunus.ai.construction.BuilderLifecycle;

/** Registered thresholds must be strictly increasing. */
public record ContextRule(QuantitySelection quantity, List<ContextThreshold> thresholds, MissingContextBand missing) {
    public ContextRule {
        BuilderLifecycle.require(quantity, "context quantity", COST);
        thresholds = List.copyOf(BuilderLifecycle.require(thresholds, "context thresholds", COST, PLURAL));
        BuilderLifecycle.require(missing, "missing context rule", COST);
    }
}
