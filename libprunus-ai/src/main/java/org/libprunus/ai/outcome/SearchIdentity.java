package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.Validation.OUTCOME;

import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.ProviderItemId;
import org.libprunus.ai.identity.ProviderResponseId;

public record SearchIdentity(ProviderResponseId response, ProviderItemId item) {

    public SearchIdentity {
        BuilderLifecycle.require(response, "provider response identity", OUTCOME);
        BuilderLifecycle.require(item, "provider item identity", OUTCOME);
    }
}
