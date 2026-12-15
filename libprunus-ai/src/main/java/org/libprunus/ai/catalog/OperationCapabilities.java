package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.Operation;

public record OperationCapabilities(Map<Operation, Set<Delivery>> allowed) {

    public OperationCapabilities {
        require(allowed, "allowed operations", DEFAULT, PLURAL);
        Map<Operation, Set<Delivery>> operations = new EnumMap<>(Operation.class);
        for (var entry : allowed.entrySet()) {
            Operation operation = require(entry.getKey(), "operation", DEFAULT);
            Set<Delivery> deliveries = require(entry.getValue(), "deliveries", DEFAULT, PLURAL);
            operations.put(operation, DEFAULT.copyOf(deliveries, "deliveries"));
        }
        allowed = Collections.unmodifiableMap(operations);
    }
}
