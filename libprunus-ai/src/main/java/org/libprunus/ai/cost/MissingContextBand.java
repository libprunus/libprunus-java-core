package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.Validation.COST;

import org.libprunus.ai.construction.BuilderLifecycle;

public sealed interface MissingContextBand permits MissingContextBand.Unpriced, MissingContextBand.Fixed {
    record Unpriced() implements MissingContextBand {}

    record Fixed(ContextBand band) implements MissingContextBand {
        public Fixed {
            BuilderLifecycle.require(band, "context band", COST);
        }
    }
}
