package org.libprunus.ai.client;

import java.util.Objects;
import org.libprunus.ai.request.CommittedHistory;

public sealed interface HistoryCommit {
    record Committed(CommittedHistory history) implements HistoryCommit {
        public Committed {
            Objects.requireNonNull(history);
        }
    }

    record Refused(PreparationProblem problem, HistoryRefusal reason) implements HistoryCommit {
        public Refused {
            Objects.requireNonNull(problem);
            Objects.requireNonNull(reason);
        }
    }
}
