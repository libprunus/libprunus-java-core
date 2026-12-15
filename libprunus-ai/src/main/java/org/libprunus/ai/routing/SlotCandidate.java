package org.libprunus.ai.routing;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.InstanceId;

public record SlotCandidate(InstanceId instance, PhysicalSlot physical, SlotGeneration generation) {

    public SlotCandidate {
        BuilderLifecycle.require(
                instance != null && physical != null && generation != null, "slot candidate fields", DEFAULT, PLURAL);
    }
}
