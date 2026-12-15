package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

public sealed interface EmbeddingProjection {

    record Remote() implements EmbeddingProjection {}

    record Local(Pooling pooling, VectorNormalization normalization) implements EmbeddingProjection {

        public Local {
            require(pooling, "embedding pooling", DEFAULT);
            require(normalization, "vector normalization", DEFAULT);
        }
    }
}
