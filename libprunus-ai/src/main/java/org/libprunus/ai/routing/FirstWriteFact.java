package org.libprunus.ai.routing;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Instant;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.ExchangeId;

public record FirstWriteFact(ExchangeId exchange, DestinationBinding destination, Instant observedAt) {

    public FirstWriteFact {
        BuilderLifecycle.require(
                exchange != null && destination != null && observedAt != null,
                "first-write fact fields",
                DEFAULT,
                PLURAL);
    }
}
