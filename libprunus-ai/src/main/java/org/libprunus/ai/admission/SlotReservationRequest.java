package org.libprunus.ai.admission;

import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.ai.routing.SlotCandidate;
import org.libprunus.ai.routing.SlotRegistration;
import org.libprunus.ai.routing.SlotTopology;
import org.libprunus.core.annotation.NotApi;

public final class SlotReservationRequest {

    private final SlotCandidate slot;
    private final DestinationBinding destination;
    private final ExchangeId exchange;
    private final Instant windowEnd;
    private final SlotRegistration registration;
    private final Duration hardTaskBound;

    private SlotReservationRequest(Builder builder) {
        slot = BuilderLifecycle.requireValue(builder.slot, "slot", DEFAULT);
        destination = BuilderLifecycle.requireValue(builder.destination, "destination", DEFAULT);
        exchange = BuilderLifecycle.requireValue(builder.exchange, "exchange", DEFAULT);
        windowEnd = BuilderLifecycle.requireValue(builder.windowEnd, "window end", DEFAULT);
        SlotTopology topology = BuilderLifecycle.requireValue(builder.topology, "slot topology", DEFAULT);
        registration = topology.registration();
        Duration bound = topology.hardTaskBounds().get(slot.physical());
        if (bound == null || !topology.candidates().contains(slot)) {
            throw RuleRefusal.refused(
                    RefusalRule.CONSTRAINT,
                    "slot",
                    new IllegalArgumentException("Slot must belong to the exclusive topology"));
        }
        hardTaskBound = bound;
        try {
            takeoverProbeAt();
        } catch (ArithmeticException | DateTimeException _) {
            throw RuleRefusal.refused(
                    RefusalRule.CONSTRAINT,
                    "window end",
                    new IllegalArgumentException("Slot recovery bounds exceed the supported range"));
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    public SlotCandidate slot() {
        return slot;
    }

    public DestinationBinding destination() {
        return destination;
    }

    public ExchangeId exchange() {
        return exchange;
    }

    public Instant windowEnd() {
        return windowEnd;
    }

    public Duration hardTaskBound() {
        return hardTaskBound;
    }

    Instant takeoverProbeAt() {
        return windowEnd.plus(hardTaskBound);
    }

    /**
     * Requires the same registration instance that issued the topology.
     */
    @NotApi
    public boolean registeredWith(SlotRegistration registration) {
        return this.registration == registration;
    }

    boolean matchesOriginal(SlotReservationRequest other) {
        return other.registeredWith(registration) && equals(other);
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof SlotReservationRequest request
                && slot.equals(request.slot)
                && destination.equals(request.destination)
                && exchange.equals(request.exchange)
                && windowEnd.equals(request.windowEnd)
                && hardTaskBound.equals(request.hardTaskBound);
    }

    @Override
    public int hashCode() {
        return Objects.hash(slot, destination, exchange, windowEnd, hardTaskBound);
    }

    public static final class Builder {

        private static final String NULL_FIELD = "Slot reservation" + BuilderLifecycle.NULL_FIELD_MESSAGE_SUFFIX;

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private Optional<SlotCandidate> slot = Optional.empty();
        private Optional<DestinationBinding> destination = Optional.empty();
        private Optional<ExchangeId> exchange = Optional.empty();
        private Optional<Instant> windowEnd = Optional.empty();
        private Optional<SlotTopology> topology = Optional.empty();

        private Builder() {}

        public Builder slot(SlotCandidate value) {
            slot = BuilderLifecycle.supplied(value, "slot", NULL_FIELD);
            return this;
        }

        public Builder destination(DestinationBinding value) {
            destination = BuilderLifecycle.supplied(value, "destination", NULL_FIELD);
            return this;
        }

        public Builder exchange(ExchangeId value) {
            exchange = BuilderLifecycle.supplied(value, "exchange", NULL_FIELD);
            return this;
        }

        public Builder windowEnd(Instant value) {
            windowEnd = BuilderLifecycle.supplied(value, "window end", NULL_FIELD);
            return this;
        }

        public Builder topology(SlotTopology value) {
            topology = BuilderLifecycle.supplied(value, "topology", NULL_FIELD);
            return this;
        }

        public SlotReservationRequest build() {
            lifecycle.consume(DEFAULT, "slot reservation request");
            return new SlotReservationRequest(this);
        }
    }
}
