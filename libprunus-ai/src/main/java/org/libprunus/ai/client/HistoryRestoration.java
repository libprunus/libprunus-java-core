package org.libprunus.ai.client;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.request.CommittedHistory;

public sealed interface HistoryRestoration {
    record Restored(CommittedHistory history) implements HistoryRestoration {
        public Restored {
            require(history, "committed history", DEFAULT);
        }
    }

    record Refused(PreparationProblem problem) implements HistoryRestoration {
        public Refused {
            require(problem, "preparation problem", DEFAULT);
        }
    }
}
