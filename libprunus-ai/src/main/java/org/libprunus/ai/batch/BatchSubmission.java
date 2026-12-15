package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.outcome.CallOutcome;
import org.libprunus.ai.outcome.HandoffStopReason;
import org.libprunus.ai.outcome.RedirectResponse;
import org.libprunus.ai.outcome.TransportEvidence;

public sealed interface BatchSubmission
        permits BatchSubmission.Accepted,
                BatchSubmission.Refused,
                BatchSubmission.TurnedAway,
                BatchSubmission.NotStarted,
                BatchSubmission.StoppedBeforeHandoff,
                BatchSubmission.Uncertain,
                BatchSubmission.Redirected {

    record Accepted(BatchAcceptedObject object) implements BatchSubmission {
        public Accepted {
            require(object, "object", DEFAULT);
        }
    }

    record Refused(CallOutcome.Refused refusal) implements BatchSubmission {
        public Refused {
            require(refusal, "refusal", DEFAULT);
        }
    }

    record TurnedAway(CallOutcome.TurnedAway refusal) implements BatchSubmission {
        public TurnedAway {
            require(refusal, "refusal", DEFAULT);
        }
    }

    record NotStarted() implements BatchSubmission {}

    record StoppedBeforeHandoff(HandoffStopReason reason) implements BatchSubmission {
        public StoppedBeforeHandoff {
            require(reason, "reason", DEFAULT);
        }
    }

    record Uncertain(TransportEvidence evidence) implements BatchSubmission {
        public Uncertain {
            require(evidence, "evidence", DEFAULT);
        }
    }

    record Redirected(RedirectResponse response) implements BatchSubmission {
        public Redirected {
            require(response, "response", DEFAULT);
        }
    }
}
