package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.outcome.HandoffEvidence;

public final class BatchWriteResult {

    private final BatchSubmission outcome;
    private final HandoffEvidence handoff;

    BatchWriteResult(BatchSubmission outcome, HandoffEvidence handoff) {
        this.outcome = require(outcome, "outcome", DEFAULT);
        this.handoff = require(handoff, "handoff", DEFAULT);
    }

    public BatchSubmission outcome() {
        return outcome;
    }

    public HandoffEvidence handoff() {
        return handoff;
    }
}
