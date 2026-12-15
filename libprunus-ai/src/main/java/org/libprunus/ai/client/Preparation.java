package org.libprunus.ai.client;

import java.util.Objects;

public sealed interface Preparation {

    record Prepared(FrozenCall call) implements Preparation {
        public Prepared {
            Objects.requireNonNull(call);
        }
    }

    record Refused(PreparationProblem problem) implements Preparation {
        public Refused {
            Objects.requireNonNull(problem);
        }
    }
}
