package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.OUTCOME;

import java.util.Arrays;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.ai.logging.RefusalRule;

public final class EmbeddingVector {

    private static final BoundRefusal DIMENSION = BoundRefusal.withMessage(
            OUTCOME, RefusalRule.LIMIT_EXCEEDED, "Embedding vector exceeds the requested dimension");

    private final double[] values;

    EmbeddingVector(double[] values, int requestedDimension) {
        BuilderLifecycle.require(values, "embedding values", OUTCOME, PLURAL);
        OUTCOME.requireNonempty(values.length != 0, "embedding values");
        requireItemCount(values.length, "embedding dimension", requestedDimension, DIMENSION);
        this.values = values.clone();
        for (double value : this.values) {
            if (!Double.isFinite(value)) {
                throw OUTCOME.invalid(RefusalRule.FINITE, "embedding values", "Embedding values must be finite");
            }
        }
    }

    public int size() {
        return values.length;
    }

    public double at(int index) {
        return values[index];
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof EmbeddingVector vector && Arrays.equals(values, vector.values);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(values);
    }
}
