package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.Validation.OUTCOME;

import java.time.Instant;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.ExchangeId;

public sealed interface HandoffEvidence permits HandoffEvidence.Unproven, HandoffEvidence.Proven {

    record Unproven() implements HandoffEvidence {}

    record Proven(ExchangeId exchange, HandoffBasis basis, Instant observedAt) implements HandoffEvidence {
        public Proven {
            BuilderLifecycle.require(exchange, "exchange identity", OUTCOME);
            BuilderLifecycle.require(basis, "handoff basis", OUTCOME);
            BuilderLifecycle.require(observedAt, "handoff observation time", OUTCOME);
        }
    }
}
