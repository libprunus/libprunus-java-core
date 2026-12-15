package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.identity.ProcessingId;

public record OperationRoute(Operation operation, Delivery delivery, ProcessingId processing) {

    public OperationRoute {
        require(operation, "route operation", DEFAULT);
        require(delivery, "route delivery", DEFAULT);
        require(processing, "processing identity", DEFAULT);
    }
}
