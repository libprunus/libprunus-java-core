package org.libprunus.ai.client;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

public sealed interface DecodingRestoration {
    record Restored(PreparedDecoding decoding) implements DecodingRestoration {
        public Restored {
            require(decoding, "prepared decoding", DEFAULT);
        }
    }

    record Refused(PreparationProblem problem) implements DecodingRestoration {
        public Refused {
            require(problem, "preparation problem", DEFAULT);
        }
    }
}
