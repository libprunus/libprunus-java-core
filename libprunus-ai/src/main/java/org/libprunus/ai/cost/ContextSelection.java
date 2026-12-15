package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.Validation.COST;

import org.libprunus.ai.construction.BuilderLifecycle;

public sealed interface ContextSelection
        permits ContextSelection.Selected, ContextSelection.Fallback, ContextSelection.NoPricedBand {
    record Selected(ContextBand band) implements ContextSelection {
        public Selected {
            BuilderLifecycle.require(band, "context band", COST);
        }
    }

    record Fallback(ContextBand band) implements ContextSelection {
        public Fallback {
            BuilderLifecycle.require(band, "context band", COST);
        }
    }

    record NoPricedBand() implements ContextSelection {}
}
