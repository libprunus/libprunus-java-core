package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.ConstructionBounds.OUTCOME_ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.isPositive;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.OUTCOME;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;

public sealed interface Answer permits Answer.Text, Answer.Vectors, Answer.Ranking {

    record Text(String text) implements Answer {
        public Text {
            ReportedText.require(text, "answer text");
        }

        @Override
        public String toString() {
            return "Text[length=" + text.length() + "]";
        }
    }

    final class Vectors implements Answer {

        private final List<EmbeddingVector> vectors;
        private final int dimension;

        public Vectors(List<EmbeddingVector> vectors, int dimension) {
            this(vectors, dimension, PROFILE);
        }

        public Vectors(List<EmbeddingVector> vectors, int dimension, ConstructionBounds bounds) {
            requireBounds(bounds);
            BuilderLifecycle.require(vectors, "embedding vectors", OUTCOME, PLURAL);
            requireItemCount(vectors.size(), "embedding vector count", bounds.items(), OUTCOME_ITEM_COUNT);
            vectors = OUTCOME.copyOf(vectors, "embedding vectors");
            BuilderLifecycle.require(
                    !vectors.isEmpty(),
                    "embedding dimension",
                    OUTCOME,
                    "Embedding vectors and a positive dimension are required");
            if (!isPositive(dimension)) {
                throw OUTCOME.invalid(
                        RefusalRule.CONSTRAINT,
                        "embedding dimension",
                        "Embedding vectors and a positive dimension are required");
            }
            for (EmbeddingVector vector : vectors) {
                if (vector.size() != dimension) {
                    throw OUTCOME.invalid(
                            RefusalRule.CONSTRAINT,
                            "embedding dimension",
                            "Embedding vectors must match the effective dimension");
                }
            }
            this.vectors = vectors;
            this.dimension = dimension;
        }

        public List<EmbeddingVector> vectors() {
            return vectors;
        }

        public int dimension() {
            return dimension;
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof Vectors value && vectors.equals(value.vectors);
        }

        @Override
        public int hashCode() {
            return 31 * vectors.hashCode() + dimension;
        }

        @Override
        public String toString() {
            return "Vectors[vectors=" + vectors + ", dimension=" + dimension + "]";
        }
    }

    final class Ranking implements Answer {

        private final List<RankedDocument> documents;

        public Ranking(List<RankedDocument> documents) {
            this(documents, PROFILE);
        }

        @NotApi
        public Ranking(List<RankedDocument> documents, ConstructionBounds bounds) {
            requireBounds(bounds);
            BuilderLifecycle.require(documents, "ranked documents", OUTCOME, PLURAL);
            requireItemCount(documents.size(), "ranked document count", bounds.items(), OUTCOME_ITEM_COUNT);
            documents = OUTCOME.copyOf(documents, "ranked documents");
            this.documents = documents;
        }

        public List<RankedDocument> documents() {
            return documents;
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof Ranking value && documents.equals(value.documents);
        }

        @Override
        public int hashCode() {
            return documents.hashCode();
        }

        @Override
        public String toString() {
            return "Ranking[documents=" + documents + "]";
        }
    }
}
