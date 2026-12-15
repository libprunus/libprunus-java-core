package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.routing.SlotTopology;

public record PhysicalResourceConstraint(CapabilityScope scope, SlotTopology topology) {

    public PhysicalResourceConstraint {
        require(scope, "physical resource scope", DEFAULT);
        require(topology, "slot topology", DEFAULT);
    }
}
