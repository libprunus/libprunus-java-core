package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

public record TransportLimits(long encodedRequestBytes, ReceptionLimits reception) {

    public TransportLimits {
        DEFAULT.requirePositive(encodedRequestBytes, "encoded request bytes");
        require(reception, "reception limits", DEFAULT, PLURAL);
    }
}
