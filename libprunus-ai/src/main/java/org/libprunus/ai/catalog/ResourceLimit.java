package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

public record ResourceLimit(ResourceKind kind, long maximum, ResourceUnit unit, CapabilityScope scope) {

    public ResourceLimit {
        require(kind, "resource kind", DEFAULT);
        DEFAULT.requirePositive(maximum, "resource maximum");
        require(unit, "resource unit", DEFAULT);
        require(scope, "resource scope", DEFAULT);
    }
}
