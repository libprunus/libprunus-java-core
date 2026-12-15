package org.libprunus.ai.protocol;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.admission.AdmissionOperation;
import org.libprunus.ai.admission.SlotReservation;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.clock.CallWindow;
import org.libprunus.ai.clock.CancellationSignal;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.identity.ModelKey;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.protocol.CallPolicy.Offered;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.ai.wire.ReceiveBoundary;
import org.libprunus.core.annotation.NotApi;

@NotApi
public final class TransportSubmission {

    private final Ticket ticket;
    private final ReceptionLimits reception;
    private final ReceiveBoundary.Format format;
    private final TransportExchange.ResponseSink response;
    private final Optional<SlotReservation> slot;
    private final Optional<ConnectionAuthorization> connectionAuthorization;

    private TransportSubmission(Builder builder) {
        ticket = require(builder.ticket, "ticket", DEFAULT);
        reception = require(builder.reception, "reception", DEFAULT);
        format = require(builder.format, "format", DEFAULT);
        response = require(builder.response, "response", DEFAULT);
        slot = Optional.ofNullable(builder.slot);
        connectionAuthorization = Optional.ofNullable(builder.connectionAuthorization);
    }

    public static Builder builder(ConstructionBounds bounds) {
        require(bounds, "construction bounds", DEFAULT);
        return new Builder();
    }

    public Ticket ticket() {
        return ticket;
    }

    public <T extends Ticket> T requireTicket(Class<T> type) {
        if (!type.isInstance(ticket)) {
            throw DEFAULT.invalid(RefusalRule.RESERVATION_MISMATCH, "send ticket", "Invalid send ticket");
        }
        return type.cast(ticket);
    }

    public ReceptionLimits reception() {
        return reception;
    }

    public boolean fitsResponseParser(int maximumHeaderCount, int maximumHeaderBytes) {
        return reception.headerCount() <= maximumHeaderCount && reception.headerBytes() <= maximumHeaderBytes;
    }

    @NotApi
    public ReceiveBoundary.Format format() {
        return format;
    }

    public TransportExchange.ResponseSink response() {
        return response;
    }

    public Optional<SlotReservation> slot() {
        return slot;
    }

    public Optional<ConnectionAuthorization> connectionAuthorization() {
        return connectionAuthorization;
    }

    @NotApi
    public interface Ticket extends AutoCloseable {
        @Override
        void close();
    }

    @NotApi
    @FunctionalInterface
    public interface PreExecute {
        PreExecuteDecision decide();
    }

    @NotApi
    public enum PreExecuteDecision {
        ALLOW,
        CLOSED,
        UNAVAILABLE
    }

    @NotApi
    public enum RetryAfterInspection {
        OMIT,
        INSPECT
    }

    public static final class OriginalAttempt {

        private final ExchangeId exchange;
        private final ModelKey model;
        private final OperationRoute route;
        private final AdmissionOperation operation;
        private final DestinationBinding destination;
        private final FrozenRequest request;
        private final CallWindow window;
        private final Optional<Instant> notAfter;
        private final CancellationSignal cancellation;
        private final Optional<PreExecute> preExecute;
        private final RetryAfterInspection retryAfterInspection;
        final @Nullable Offered<?> offered;
        private final AtomicBoolean reserved = new AtomicBoolean();

        private OriginalAttempt(Builder builder) {
            exchange = require(builder.exchange, "exchange", DEFAULT);
            model = require(builder.model, "model", DEFAULT);
            route = require(builder.route, "route", DEFAULT);
            operation = require(builder.operation, "operation", DEFAULT);
            destination = require(builder.destination, "destination", DEFAULT);
            request = require(builder.request, "request", DEFAULT);
            window = require(builder.window, "window", DEFAULT);
            notAfter = Optional.ofNullable(builder.notAfter);
            cancellation = require(builder.cancellation, "cancellation", DEFAULT);
            preExecute = Optional.ofNullable(builder.preExecute);
            retryAfterInspection = builder.retryAfterInspection;
            offered = builder.offered;
        }

        @NotApi
        public static Builder builder(ConstructionBounds bounds) {
            require(bounds, "construction bounds", DEFAULT);
            return new Builder();
        }

        public ExchangeId exchange() {
            return exchange;
        }

        public ModelKey model() {
            return model;
        }

        public OperationRoute route() {
            return route;
        }

        public AdmissionOperation operation() {
            return operation;
        }

        public DestinationBinding destination() {
            return destination;
        }

        @NotApi
        public FrozenRequest request() {
            return request;
        }

        @NotApi
        public CallWindow window() {
            return window;
        }

        @NotApi
        public Optional<Instant> notAfter() {
            return notAfter;
        }

        @NotApi
        public CancellationSignal cancellation() {
            return cancellation;
        }

        @NotApi
        public Optional<PreExecute> preExecute() {
            return preExecute;
        }

        @NotApi
        public RetryAfterInspection retryAfterInspection() {
            return retryAfterInspection;
        }

        @NotApi
        public boolean reserveOnce() {
            return reserved.compareAndSet(false, true);
        }

        @NotApi
        public static final class Builder {

            private final BuilderLifecycle lifecycle = new BuilderLifecycle();
            private @Nullable ExchangeId exchange;
            private @Nullable ModelKey model;
            private @Nullable OperationRoute route;
            private @Nullable AdmissionOperation operation;
            private @Nullable DestinationBinding destination;
            private @Nullable FrozenRequest request;
            private @Nullable CallWindow window;
            private @Nullable Instant notAfter;
            private @Nullable CancellationSignal cancellation;
            private @Nullable PreExecute preExecute;
            private RetryAfterInspection retryAfterInspection = RetryAfterInspection.OMIT;
            private @Nullable Offered<?> offered;

            private Builder() {}

            public Builder exchange(ExchangeId value) {
                exchange = require(value, "exchange", DEFAULT);
                return this;
            }

            public Builder model(ModelKey value) {
                model = require(value, "model", DEFAULT);
                return this;
            }

            public Builder route(OperationRoute value) {
                route = require(value, "route", DEFAULT);
                return this;
            }

            public Builder operation(AdmissionOperation value) {
                operation = require(value, "operation", DEFAULT);
                return this;
            }

            public Builder destination(DestinationBinding value) {
                destination = require(value, "destination", DEFAULT);
                return this;
            }

            public Builder request(FrozenRequest value) {
                request = require(value, "request", DEFAULT);
                return this;
            }

            public Builder window(CallWindow value) {
                window = require(value, "window", DEFAULT);
                return this;
            }

            public Builder notAfter(Instant value) {
                notAfter = require(value, "not after", DEFAULT);
                return this;
            }

            public Builder cancellation(CancellationSignal value) {
                cancellation = require(value, "cancellation", DEFAULT);
                return this;
            }

            public Builder preExecute(PreExecute value) {
                preExecute = require(value, "pre execute", DEFAULT);
                return this;
            }

            public Builder retryAfterInspection(RetryAfterInspection value) {
                retryAfterInspection = require(value, "retry after inspection", DEFAULT);
                return this;
            }

            public <C, F extends Enum<F> & CallPolicy.Field> Builder callValues(CallPolicy<C, F> policy, C values) {
                return callValues(new Offered<>(policy, values));
            }

            @NotApi
            public Builder callValues(Offered<?> value) {
                offered = value;
                return this;
            }

            public OriginalAttempt build() {
                lifecycle.consume(DEFAULT, "original attempt");
                return new OriginalAttempt(this);
            }
        }
    }

    @NotApi
    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private @Nullable Ticket ticket;
        private @Nullable ReceptionLimits reception;
        private ReceiveBoundary.@Nullable Format format;
        private TransportExchange.@Nullable ResponseSink response;
        private @Nullable SlotReservation slot;
        private @Nullable ConnectionAuthorization connectionAuthorization;

        private Builder() {}

        public Builder ticket(Ticket value) {
            ticket = require(value, "ticket", DEFAULT);
            return this;
        }

        public Builder reception(ReceptionLimits value) {
            reception = require(value, "reception", DEFAULT);
            return this;
        }

        @NotApi
        public Builder format(ReceiveBoundary.Format value) {
            format = require(value, "format", DEFAULT);
            return this;
        }

        public Builder response(TransportExchange.ResponseSink value) {
            response = require(value, "response", DEFAULT);
            return this;
        }

        public Builder slot(SlotReservation value) {
            slot = require(value, "slot", DEFAULT);
            return this;
        }

        public Builder connectionAuthorization(ConnectionAuthorization value) {
            connectionAuthorization = require(value, "connection authorization", DEFAULT);
            return this;
        }

        public TransportSubmission build() {
            lifecycle.consume(DEFAULT, "transport submission");
            return new TransportSubmission(this);
        }
    }
}
