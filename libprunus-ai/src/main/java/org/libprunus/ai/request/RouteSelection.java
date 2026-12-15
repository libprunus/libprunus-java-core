package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.ModelIdentity;
import org.libprunus.ai.identity.ProcessingId;
import org.libprunus.core.annotation.NotApi;

public final class RouteSelection {

    private final ModelIdentity model;
    private final ProcessingId processing;
    private final Delivery delivery;

    private RouteSelection(Builder builder) {
        model = require(builder.model, "model", DEFAULT);
        processing = require(builder.processing, "processing", DEFAULT);
        delivery = require(builder.delivery, "delivery", DEFAULT);
    }

    public static Builder builder() {
        return new Builder();
    }

    @NotApi
    public ModelIdentity model() {
        return model;
    }

    @NotApi
    public ProcessingId processing() {
        return processing;
    }

    @NotApi
    public Delivery delivery() {
        return delivery;
    }

    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable ModelIdentity model;
        private @Nullable ProcessingId processing;
        private @Nullable Delivery delivery;

        private Builder() {}

        public Builder model(ModelIdentity value) {
            model = require(value, "model", DEFAULT);
            return this;
        }

        public Builder processing(ProcessingId value) {
            processing = require(value, "processing", DEFAULT);
            return this;
        }

        public Builder delivery(Delivery value) {
            delivery = require(value, "delivery", DEFAULT);
            return this;
        }

        public RouteSelection build() {
            lifecycle.consume(DEFAULT, "route selection");
            return new RouteSelection(this);
        }
    }
}
