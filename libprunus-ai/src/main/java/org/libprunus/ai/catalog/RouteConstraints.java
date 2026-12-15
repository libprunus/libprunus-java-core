package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;

public final class RouteConstraints {

    private final RetentionPolicy retention;
    private final TransportLimits transport;
    private final RouteCacheRestrictions cache;
    private final Optional<EmbeddingCapability> embedding;
    private final Optional<BatchLimits> batch;

    private RouteConstraints(Builder builder) {
        retention = require(builder.retention, "retention", DEFAULT);
        transport = require(builder.transport, "transport", DEFAULT);
        cache = require(builder.cache, "cache", DEFAULT);
        embedding = builder.embedding;
        batch = builder.batch;
    }

    public static Builder builder() {
        return new Builder();
    }

    public RetentionPolicy retention() {
        return retention;
    }

    public TransportLimits transport() {
        return transport;
    }

    public RouteCacheRestrictions cache() {
        return cache;
    }

    public Optional<EmbeddingCapability> embedding() {
        return embedding;
    }

    public Optional<BatchLimits> batch() {
        return batch;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof RouteConstraints value
                && retention.equals(value.retention)
                && transport.equals(value.transport)
                && cache.equals(value.cache)
                && embedding.equals(value.embedding)
                && batch.equals(value.batch);
    }

    @Override
    public int hashCode() {
        int hash = retention.hashCode();
        hash = 31 * hash + transport.hashCode();
        hash = 31 * hash + cache.hashCode();
        hash = 31 * hash + embedding.hashCode();
        return 31 * hash + batch.hashCode();
    }

    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable RetentionPolicy retention;
        private @Nullable TransportLimits transport;
        private @Nullable RouteCacheRestrictions cache;
        private Optional<EmbeddingCapability> embedding = Optional.empty();
        private Optional<BatchLimits> batch = Optional.empty();

        private Builder() {}

        public Builder retention(RetentionPolicy value) {
            retention = require(value, "retention", DEFAULT);
            return this;
        }

        public Builder transport(TransportLimits value) {
            transport = require(value, "transport", DEFAULT);
            return this;
        }

        public Builder cache(RouteCacheRestrictions value) {
            cache = require(value, "cache", DEFAULT);
            return this;
        }

        public Builder embedding(EmbeddingCapability value) {
            embedding = Optional.of(require(value, "embedding", DEFAULT));
            return this;
        }

        public Builder batch(BatchLimits value) {
            batch = Optional.of(require(value, "batch", DEFAULT));
            return this;
        }

        public RouteConstraints build() {
            lifecycle.consume(DEFAULT, "route constraints");
            return new RouteConstraints(this);
        }
    }
}
