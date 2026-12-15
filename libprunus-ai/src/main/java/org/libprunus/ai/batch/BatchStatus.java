package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.List;
import org.libprunus.ai.outcome.RedirectResponse;
import org.libprunus.ai.outcome.TransportEvidence;

public sealed interface BatchStatus
        permits BatchStatus.Pending,
                BatchStatus.Ready,
                BatchStatus.Failed,
                BatchStatus.Unavailable,
                BatchStatus.Redirected {

    record Pending() implements BatchStatus {}

    record Ready(List<BatchObject> objects) implements BatchStatus {
        private static final int MAXIMUM_OBJECTS = 2;

        public Ready {
            String subject = "batch status objects";
            List<BatchObject> supplied = require(objects, subject, DEFAULT, PLURAL);
            requireItemCount(supplied.size(), subject, MAXIMUM_OBJECTS, ITEM_COUNT);
            objects = DEFAULT.copyOf(supplied, subject);
        }
    }

    record Failed(TransportEvidence evidence) implements BatchStatus {
        public Failed {
            require(evidence, "evidence", DEFAULT);
        }
    }

    record Unavailable() implements BatchStatus {}

    record Redirected(RedirectResponse response) implements BatchStatus {
        public Redirected {
            require(response, "response", DEFAULT);
        }
    }
}
