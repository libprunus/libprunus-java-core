package org.libprunus.ai.protocol;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.net.URI;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.ModelRegistration;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.CacheDomain;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.routing.CacheIsolation;
import org.libprunus.ai.routing.EndpointAuthentication;
import org.libprunus.ai.routing.EndpointRegistration;
import org.libprunus.core.annotation.NotApi;

public final class ProtocolRegistration {

    private final VerifiedDirectRoute.@Nullable Deployment directRoutes;
    private final ModelRegistration model;
    private final Endpoint endpoint;
    private final @Nullable String credentialHeader;
    private final ConstructionBounds bounds;

    private ProtocolRegistration(Builder builder) {
        bounds = builder.bounds;
        model = require(builder.model, "model registration", DEFAULT);
        var installed = require(builder.endpoint, "endpoint registration", DEFAULT);
        endpoint = new Endpoint(installed);
        credentialHeader =
                installed.authentication() instanceof EndpointAuthentication.RawHeader raw ? raw.name() : null;
        directRoutes = installed.proxy().isEmpty() ? builder.directRoutes : null;
        DestinationBinding.requireDestination(model.endpoint(), endpoint.destination());
    }

    @NotApi
    public void requireProtocolField(String name) {
        DEFAULT.requireCondition(
                !name.equalsIgnoreCase(credentialHeader),
                "credential header",
                org.libprunus.ai.logging.RefusalRule.CONSTRAINT,
                "Credential header conflicts with protocol field");
    }

    public static Builder builder() {
        return builder(ConstructionBounds.PROFILE);
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(ConstructionBounds.requireBounds(bounds));
    }

    @NotApi
    public ConstructionBounds bounds() {
        return bounds;
    }

    @NotApi
    public ModelRegistration model() {
        return model;
    }

    @NotApi
    public Endpoint endpoint() {
        return endpoint;
    }

    @NotApi
    public Optional<VerifiedDirectRoute> verifiedDirectRoute(OperationRoute route, String serverBuild) {
        if (directRoutes == null
                || route.operation() != Operation.RERANK
                || route.delivery() != Delivery.SINGLE
                || !model.routes().containsKey(route)) {
            return Optional.empty();
        }
        return directRoutes
                .rankPool(model.identity(), route)
                .filter(pool -> model.equals(pool.model())
                        && route.equals(pool.route())
                        && endpoint.destination().equals(pool.destination())
                        && endpoint.origin().equals(pool.origin())
                        && endpoint.origin().getRawPath().equals(pool.origin().getRawPath())
                        && pool.serverBuild().equals(serverBuild))
                .map(VerifiedDirectRoute::new);
    }

    @NotApi
    public static final class Endpoint {

        private final DestinationBinding destination;
        private final URI origin;
        private final CacheDomain cacheDomain;
        private final CacheIsolation isolation;

        private Endpoint(EndpointRegistration endpoint) {
            destination = endpoint.destination();
            origin = endpoint.origin();
            cacheDomain = endpoint.cacheDomain();
            isolation = endpoint.isolation();
        }

        public DestinationBinding destination() {
            return destination;
        }

        public URI origin() {
            return origin;
        }

        public CacheDomain cacheDomain() {
            return cacheDomain;
        }

        public CacheIsolation isolation() {
            return isolation;
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof Endpoint value
                    && destination.equals(value.destination)
                    && origin.equals(value.origin)
                    && origin.getRawPath().equals(value.origin.getRawPath())
                    && cacheDomain.equals(value.cacheDomain)
                    && isolation == value.isolation;
        }

        @Override
        public int hashCode() {
            int hash = 31 * destination.hashCode() + origin.hashCode();
            hash = 31 * hash + origin.getRawPath().hashCode();
            hash = 31 * hash + cacheDomain.hashCode();
            return 31 * hash + isolation.hashCode();
        }
    }

    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private VerifiedDirectRoute.@Nullable Deployment directRoutes;
        private @Nullable ModelRegistration model;
        private @Nullable EndpointRegistration endpoint;

        private final ConstructionBounds bounds;

        private Builder(ConstructionBounds bounds) {
            this.bounds = bounds;
        }

        public Builder directRoutes(VerifiedDirectRoute.Deployment value) {
            directRoutes = require(value, "direct deployment", DEFAULT);
            return this;
        }

        public Builder model(ModelRegistration value) {
            model = require(value, "model registration", DEFAULT);
            return this;
        }

        public Builder endpoint(EndpointRegistration value) {
            endpoint = require(value, "endpoint registration", DEFAULT);
            return this;
        }

        public ProtocolRegistration build() {
            lifecycle.consume(DEFAULT, "protocol registration");
            return new ProtocolRegistration(this);
        }
    }
}
