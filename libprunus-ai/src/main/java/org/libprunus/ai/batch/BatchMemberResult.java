package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.identity.CustomId;
import org.libprunus.ai.outcome.CallOutcome;

public record BatchMemberResult(CustomId id, CallOutcome outcome) {

    public BatchMemberResult {
        require(id, "id", DEFAULT);
        require(outcome, "outcome", DEFAULT);
    }
}
