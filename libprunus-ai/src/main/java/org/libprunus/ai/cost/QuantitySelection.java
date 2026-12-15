package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.COST;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Set;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.usage.Dimension;
import org.libprunus.ai.usage.QuantitySource;

public record QuantitySelection(Dimension dimension, Set<QuantitySource> sources) {
    public QuantitySelection {
        BuilderLifecycle.require(dimension, "quantity dimension", COST);
        sources = Set.copyOf(BuilderLifecycle.require(sources, "quantity sources", COST, PLURAL));
        BuilderLifecycle.require(!sources.isEmpty(), "at least one quantity source", DEFAULT);
    }
}
