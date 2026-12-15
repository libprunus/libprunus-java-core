package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.ConstructionBounds;

public final class EmbeddingCapability {

    private final int defaultDimension;
    private final Set<Integer> requestedDimensions;
    private final EmbeddingProjection projection;

    public EmbeddingCapability(int defaultDimension, Set<Integer> requestedDimensions, EmbeddingProjection projection) {
        this(defaultDimension, requestedDimensions, projection, PROFILE);
    }

    public EmbeddingCapability(
            int defaultDimension,
            Set<Integer> requestedDimensions,
            EmbeddingProjection projection,
            ConstructionBounds bounds) {
        requireBounds(bounds);
        requireItemCount(
                require(requestedDimensions, "requested embedding dimensions", DEFAULT, PLURAL)
                        .size(),
                "requested embedding dimensions",
                bounds.items(),
                ITEM_COUNT);
        DEFAULT.requirePositive(defaultDimension, "default embedding dimension");
        for (Integer dimension : requestedDimensions) {
            int supplied = require(dimension, "requested embedding dimension", DEFAULT);
            DEFAULT.requirePositive(supplied, "requested embedding dimension");
        }
        requestedDimensions = Set.copyOf(requestedDimensions);
        require(projection, "embedding projection", DEFAULT);
        this.defaultDimension = defaultDimension;
        this.requestedDimensions = requestedDimensions;
        this.projection = projection;
    }

    public int defaultDimension() {
        return defaultDimension;
    }

    public Set<Integer> requestedDimensions() {
        return requestedDimensions;
    }

    public EmbeddingProjection projection() {
        return projection;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof EmbeddingCapability value
                && defaultDimension == value.defaultDimension
                && requestedDimensions.equals(value.requestedDimensions)
                && projection.equals(value.projection);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * defaultDimension + requestedDimensions.hashCode()) + projection.hashCode();
    }

    @Override
    public String toString() {
        return "EmbeddingCapability[defaultDimension=" + defaultDimension + ", requestedDimensions="
                + requestedDimensions + ", projection=" + projection + "]";
    }
}
