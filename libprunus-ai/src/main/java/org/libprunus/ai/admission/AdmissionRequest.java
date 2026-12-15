package org.libprunus.ai.admission;

import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Instant;
import java.util.Optional;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.BatchStageId;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.ModelIdentity;
import org.libprunus.ai.routing.SlotCandidate;

public final class AdmissionRequest {

    private final AdmissionOperation operation;
    private final DestinationBinding destination;
    private final ModelIdentity model;
    private final Optional<BatchStageId> stage;
    private final Optional<SlotCandidate> slot;
    private final Optional<Instant> notAfter;

    private AdmissionRequest(Builder builder) {
        operation = BuilderLifecycle.requireValue(builder.operation, "operation", DEFAULT);
        destination = BuilderLifecycle.requireValue(builder.destination, "destination", DEFAULT);
        model = BuilderLifecycle.requireValue(builder.model, "model", DEFAULT);
        stage = builder.stage;
        slot = builder.slot;
        notAfter = builder.notAfter;
    }

    public static Builder builder() {
        return new Builder();
    }

    public AdmissionOperation operation() {
        return operation;
    }

    public DestinationBinding destination() {
        return destination;
    }

    public ModelIdentity model() {
        return model;
    }

    public Optional<BatchStageId> stage() {
        return stage;
    }

    public Optional<SlotCandidate> slot() {
        return slot;
    }

    public Optional<Instant> notAfter() {
        return notAfter;
    }

    public static final class Builder {

        private static final String NULL_FIELD = "Admission" + BuilderLifecycle.NULL_FIELD_MESSAGE_SUFFIX;

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private Optional<AdmissionOperation> operation = Optional.empty();
        private Optional<DestinationBinding> destination = Optional.empty();
        private Optional<ModelIdentity> model = Optional.empty();
        private Optional<BatchStageId> stage = Optional.empty();
        private Optional<SlotCandidate> slot = Optional.empty();
        private Optional<Instant> notAfter = Optional.empty();

        private Builder() {}

        public Builder operation(AdmissionOperation value) {
            operation = BuilderLifecycle.supplied(value, "operation", NULL_FIELD);
            return this;
        }

        public Builder destination(DestinationBinding value) {
            destination = BuilderLifecycle.supplied(value, "destination", NULL_FIELD);
            return this;
        }

        public Builder model(ModelIdentity value) {
            model = BuilderLifecycle.supplied(value, "model", NULL_FIELD);
            return this;
        }

        public Builder stage(BatchStageId value) {
            stage = BuilderLifecycle.supplied(value, "stage", NULL_FIELD);
            return this;
        }

        public Builder slot(SlotCandidate value) {
            slot = BuilderLifecycle.supplied(value, "slot", NULL_FIELD);
            return this;
        }

        public Builder notAfter(Instant value) {
            notAfter = BuilderLifecycle.supplied(value, "not after", NULL_FIELD);
            return this;
        }

        public AdmissionRequest build() {
            lifecycle.consume(DEFAULT, "admission request");
            return new AdmissionRequest(this);
        }
    }
}
