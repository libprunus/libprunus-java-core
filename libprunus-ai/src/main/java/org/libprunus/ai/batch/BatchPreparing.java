package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

public sealed interface BatchPreparing permits BatchPreparing.Prepared, BatchPreparing.Refused {

    record Prepared(FrozenBatchStage stage) implements BatchPreparing {
        public Prepared {
            require(stage, "stage", DEFAULT);
        }
    }

    record Refused(BatchPreparationProblem problem) implements BatchPreparing {
        public Refused {
            require(problem, "problem", DEFAULT);
        }
    }
}
