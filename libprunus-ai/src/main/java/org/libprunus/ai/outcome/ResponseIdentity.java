package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.Validation.OUTCOME;

import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.ModelIdentity;
import org.libprunus.ai.identity.ProviderResponseId;

public record ResponseIdentity(ProviderResponseId response, ModelIdentity model) {

    public ResponseIdentity {
        BuilderLifecycle.require(response, "provider response identity", OUTCOME);
        BuilderLifecycle.require(model, "model identity", OUTCOME);
    }
}
