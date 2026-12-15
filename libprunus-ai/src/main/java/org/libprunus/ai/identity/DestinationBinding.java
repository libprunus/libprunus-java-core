package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;

public record DestinationBinding(EndpointId endpoint, ReceiverId receiver, AccountId account) {

    public DestinationBinding {
        BuilderLifecycle.require(endpoint, "endpoint", DEFAULT);
        BuilderLifecycle.require(receiver, "receiver", DEFAULT);
        BuilderLifecycle.require(account, "account", DEFAULT);
    }

    @NotApi
    public static void requireDestination(EndpointId endpoint, DestinationBinding destination) {
        require(endpoint, "registration endpoint", DEFAULT);
        require(destination, "destination binding", DEFAULT);
        if (!endpoint.equals(destination.endpoint())) {
            throw DEFAULT.invalid(
                    RefusalRule.CONSTRAINT,
                    "registration endpoint",
                    "Registration endpoint differs from the destination");
        }
    }
}
