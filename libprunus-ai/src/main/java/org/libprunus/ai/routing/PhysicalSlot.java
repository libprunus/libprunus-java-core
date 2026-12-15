package org.libprunus.ai.routing;

import static org.libprunus.ai.construction.ConstructionBounds.isNonnegative;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.BackendId;
import org.libprunus.ai.logging.RefusalRule;

public record PhysicalSlot(BackendId backend, int number) {

    private static final String INVALID_SLOT = "Invalid physical slot";

    public PhysicalSlot {
        BuilderLifecycle.require(backend, "physical slot", DEFAULT, INVALID_SLOT);
        if (!isNonnegative(number)) {
            throw DEFAULT.invalid(RefusalRule.INVALID_INPUT, "physical slot", INVALID_SLOT);
        }
    }
}
