package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.Validation.OUTCOME;

import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.ProviderItemId;
import org.libprunus.ai.identity.ProviderResponseId;

public record AnswerContentIdentity(ProviderResponseId response, ProviderItemId item, int contentIndex) {

    public AnswerContentIdentity {
        BuilderLifecycle.require(response, "provider response identity", OUTCOME);
        BuilderLifecycle.require(item, "provider item identity", OUTCOME);
        OUTCOME.requireNonnegative(contentIndex, "content index");
    }
}
