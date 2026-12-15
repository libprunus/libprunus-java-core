package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.AdapterIdentity;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.routing.CachePartition;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonValue;

public final class CallRequest {

    public record Original(
            FrozenRequest wire, DestinationBinding destination, AdapterIdentity adapter, Bytes semantics) {}

    public enum AutomaticCache {
        PROVIDER_DEFAULT,
        IMPLICIT,
        EPHEMERAL
    }

    private final List<List<JsonValue>> pending;
    private final Optional<Original> original;
    private final List<NamedValue> facts;
    private final RequestAnnotation annotation;
    private final OptionalInt remainingSearches;
    private final AutomaticCache automaticCache;
    private final RouteSelection route;
    private final ModelInput input;
    private final Optional<CachePartition> partition;
    private final CacheIntent cache;
    private final Optional<Instant> notAfter;
    private final Optional<Boolean> storeResponse;

    private CallRequest(Builder builder) {
        pending = builder.pending;
        facts = builder.facts;
        original = builder.original;
        annotation = builder.annotation;
        remainingSearches = builder.remainingSearches;
        automaticCache = builder.automaticCache;
        route = require(builder.route, "route", DEFAULT);
        input = require(builder.input, "input", DEFAULT);
        partition = builder.partition;
        cache = require(builder.cache, "cache", DEFAULT);
        if (cache == CacheIntent.REUSE) {
            CachePartition.requireForReuse(partition);
        }
        notAfter = builder.notAfter;
        storeResponse = builder.storeResponse;
    }

    public List<NamedValue> facts() {
        return facts;
    }

    public Optional<Original> original() {
        return original;
    }

    public RequestAnnotation annotation() {
        return annotation;
    }

    public OptionalInt remainingSearches() {
        return remainingSearches;
    }

    public AutomaticCache automaticCache() {
        return automaticCache;
    }

    @NotApi
    public List<List<JsonValue>> pending() {
        return pending;
    }

    @NotApi
    public CallRequest resume(List<JsonValue> parts) {
        var next = copy();
        var appended = new ArrayList<>(pending);
        appended.add(List.copyOf(parts));
        next.pending = List.copyOf(appended);
        next.original = Optional.empty();
        next.annotation = RequestAnnotation.EMPTY;
        return next.build();
    }

    public Builder copy() {
        var builder = new Builder();
        builder.pending = pending;
        builder.input = input;
        builder.route = route;
        builder.cache = cache;
        builder.partition = partition;
        builder.notAfter = notAfter;
        builder.storeResponse = storeResponse;
        builder.facts = facts;
        builder.original = original;
        builder.annotation = annotation;
        builder.remainingSearches = remainingSearches;
        builder.automaticCache = automaticCache;
        return builder;
    }

    public static Builder builder() {
        return new Builder();
    }

    @NotApi
    public RouteSelection route() {
        return route;
    }

    @NotApi
    public ModelInput input() {
        return input;
    }

    @NotApi
    public Optional<CachePartition> partition() {
        return partition;
    }

    @NotApi
    public CacheIntent cache() {
        return cache;
    }

    @NotApi
    public Optional<Instant> notAfter() {
        return notAfter;
    }

    public Optional<Boolean> storeResponse() {
        return storeResponse;
    }

    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable RouteSelection route;
        private @Nullable ModelInput input;
        private Optional<CachePartition> partition = Optional.empty();
        private @Nullable CacheIntent cache;
        private Optional<Instant> notAfter = Optional.empty();
        private Optional<Boolean> storeResponse = Optional.empty();

        private List<List<JsonValue>> pending = List.of();
        private List<NamedValue> facts = List.of();
        private Optional<Original> original = Optional.empty();
        private RequestAnnotation annotation = RequestAnnotation.EMPTY;
        private OptionalInt remainingSearches = OptionalInt.empty();
        private AutomaticCache automaticCache = AutomaticCache.PROVIDER_DEFAULT;

        private Builder() {}

        public Builder facts(List<NamedValue> values) {
            facts = List.copyOf(values);
            return this;
        }

        public Builder original(Original value) {
            original = Optional.of(value);
            return this;
        }

        public Builder annotation(RequestAnnotation value) {
            annotation = require(value, "request annotation", DEFAULT);
            return this;
        }

        public Builder remainingSearches(int value) {
            remainingSearches = OptionalInt.of(value);
            return this;
        }

        public Builder automaticCache(AutomaticCache value) {
            automaticCache = require(value, "automatic caching", DEFAULT);
            return this;
        }

        public Builder route(RouteSelection value) {
            route = require(value, "route", DEFAULT);
            return this;
        }

        public Builder input(ModelInput value) {
            input = require(value, "input", DEFAULT);
            return this;
        }

        public Builder partition(CachePartition value) {
            partition = Optional.of(require(value, "partition", DEFAULT));
            return this;
        }

        public Builder cache(CacheIntent value) {
            cache = require(value, "cache", DEFAULT);
            return this;
        }

        public Builder notAfter(Instant value) {
            notAfter = Optional.of(require(value, "not after", DEFAULT));
            return this;
        }

        public Builder storeResponse(boolean value) {
            storeResponse = Optional.of(value);
            return this;
        }

        public CallRequest build() {
            lifecycle.consume(DEFAULT, "call request");
            return new CallRequest(this);
        }
    }
}
