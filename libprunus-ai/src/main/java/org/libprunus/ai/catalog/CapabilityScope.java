package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Optional;

/**
 * @param route the operation route
 * @param invocation the invocation kind when the scope is restricted to one
 */
public record CapabilityScope(OperationRoute route, Optional<InvocationKind> invocation) {

    public CapabilityScope {
        require(route, "capability route", DEFAULT);
        require(invocation, "capability invocation option", DEFAULT);
    }
}
