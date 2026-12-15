package org.libprunus.ai.client;

import java.util.Objects;
import org.libprunus.ai.request.AnswerFormat;
import org.libprunus.ai.request.ToolOffer;

public sealed interface EffectiveShape {
    record Generation(AnswerFormat format, ToolOffer tools) implements EffectiveShape {
        public Generation {
            Objects.requireNonNull(format);
            Objects.requireNonNull(tools);
        }
    }

    record Embedding(int inputCount, int dimension) implements EffectiveShape {
        public Embedding {
            if (inputCount < 1 || dimension < 1) {
                throw new IllegalArgumentException("Embedding count and dimension must be positive");
            }
        }
    }

    record Reranking(int inputCount, int limit) implements EffectiveShape {
        public Reranking {
            if (limit < 1 || limit > inputCount) {
                throw new IllegalArgumentException("Ranking limit must fit the input");
            }
        }
    }
}
