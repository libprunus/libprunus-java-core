package org.libprunus.ai.protocol;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.InstantSource;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.LongSupplier;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.admission.LargeResponsePermits;
import org.libprunus.ai.admission.SendCapacityPool;
import org.libprunus.ai.admission.SlotCoordinator;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.routing.EndpointAuthentication;
import org.libprunus.ai.routing.EndpointRegistration;
import org.libprunus.ai.routing.FirstWriteObservation;
import org.libprunus.ai.routing.SlotRegistration;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.ai.wire.Header;
import org.libprunus.ai.wire.HttpMethod;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.credential.CredentialSource;

@NotApi
public final class TransportConfiguration {

    private final List<Endpoint> endpoints;
    private final SendCapacityPool capacity;
    private final LargeResponsePermits largeResponsePermits;
    private final InstantSource utc;
    private final LongSupplier monotonicTime;
    private final ScheduledExecutorService scheduler;
    private final Optional<SlotCoordinator> slotCoordinator;
    private final Optional<FirstWriteObservation> firstWriteObservation;
    private final Optional<TraceContextSource> traceContextSource;
    private final Optional<CallPolicy<?, ?>> callPolicy;
    private final ConstructionBounds bounds;

    private TransportConfiguration(Builder builder) {
        endpoints = bounded(builder.endpoints, Endpoint.class, builder.bounds, "endpoints");
        capacity = require(builder.capacity, "capacity", DEFAULT);
        largeResponsePermits = require(builder.largeResponsePermits, "large response permits", DEFAULT);
        utc = require(builder.utc, "UTC clock", DEFAULT);
        monotonicTime = require(builder.monotonicTime, "monotonic time", DEFAULT);
        scheduler = require(builder.scheduler, "scheduler", DEFAULT);
        slotCoordinator = Optional.ofNullable(builder.slotCoordinator);
        firstWriteObservation = Optional.ofNullable(builder.firstWriteObservation);
        traceContextSource = Optional.ofNullable(builder.traceContextSource);
        callPolicy = Optional.ofNullable(builder.callPolicy);
        bounds = builder.bounds;
        for (var endpoint : endpoints) {
            if (endpoint.registration().authentication() instanceof EndpointAuthentication.RawHeader raw) {
                Header.requireName(raw.name(), bounds.headerFieldBytes());
                callPolicy.ifPresent(policy -> policy.requireUnclaimed(raw.name()));
            }
        }
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(require(bounds, "construction bounds", DEFAULT));
    }

    public List<Endpoint> endpoints() {
        return endpoints;
    }

    public SendCapacityPool capacity() {
        return capacity;
    }

    public LargeResponsePermits largeResponsePermits() {
        return largeResponsePermits;
    }

    public InstantSource utc() {
        return utc;
    }

    public LongSupplier monotonicTime() {
        return monotonicTime;
    }

    public ScheduledExecutorService scheduler() {
        return scheduler;
    }

    public Optional<SlotCoordinator> slotCoordinator() {
        return slotCoordinator;
    }

    public Optional<FirstWriteObservation> firstWriteObservation() {
        return firstWriteObservation;
    }

    public Optional<TraceContextSource> traceContextSource() {
        return traceContextSource;
    }

    public Optional<CallPolicy<?, ?>> callPolicy() {
        return callPolicy;
    }

    public void validateRequest(FrozenRequest request, boolean head) {
        request.requireTransportHeaders(bounds);
        if (head && (request.method() != HttpMethod.GET || request.body().size() != 0)) {
            throw org.libprunus.ai.construction.Validation.WIRE.invalid(
                    RefusalRule.CONSTRAINT, "HEAD request", "HEAD requires a bodyless frozen GET");
        }
    }

    public void validateTrace(TraceContext trace) {
        Header.builder(bounds).value(trace.traceparent());
        trace.tracestate().ifPresent(value -> Header.builder(bounds).value(value));
    }

    public ConstructionBounds bounds() {
        return bounds;
    }

    private static <T> List<T> bounded(
            @Nullable List<T> entries, Class<T> type, ConstructionBounds bounds, String subject) {
        var required = require(entries, subject, DEFAULT);
        ConstructionBounds.requireItemCount(required.size(), subject, bounds.items(), ConstructionBounds.ITEM_COUNT);
        DEFAULT.requireCondition(!required.isEmpty(), subject, RefusalRule.NONEMPTY, "Transport entries are required");
        for (Object entry : required) {
            DEFAULT.requireCondition(
                    type.isInstance(entry), subject, RefusalRule.CONSTRAINT, "Invalid transport entry");
        }
        return DEFAULT.copyOf(required, subject);
    }

    private static String validatedTraceHeaderValue(@Nullable String value, ConstructionBounds bounds, String subject) {
        var text = require(value, subject, DEFAULT);
        Header.builder(bounds).name(subject).value(text);
        return text;
    }

    @FunctionalInterface
    public interface TraceContextSource {
        Optional<TraceContext> forExchange(ExchangeId exchange);
    }

    @NotApi
    public static final class Endpoint {

        private final EndpointRegistration registration;
        private final Optional<CredentialSource> credentials;
        private final List<ReceptionLimits> receptionProfiles;
        private final int maximumHeaderCount;
        private final int maximumHeaderBytes;
        private final Optional<SSLContext> tlsContext;
        private final Optional<SlotRegistration> slotRegistration;

        private Endpoint(Builder builder) {
            registration = require(builder.registration, "registration", DEFAULT);
            credentials = Optional.ofNullable(builder.credentials);
            receptionProfiles =
                    bounded(builder.receptionProfiles, ReceptionLimits.class, builder.bounds, "reception profiles");
            int headerCount = 0;
            int headerBytes = 0;
            for (var profile : receptionProfiles) {
                headerCount = Math.max(headerCount, profile.headerCount());
                headerBytes = Math.max(headerBytes, profile.headerBytes());
            }
            maximumHeaderCount = headerCount;
            maximumHeaderBytes = headerBytes;
            tlsContext = Optional.ofNullable(builder.tlsContext);
            slotRegistration = Optional.ofNullable(builder.slotRegistration);
            DEFAULT.requireCondition(
                    registration.authentication().requiresCredential() == credentials.isPresent(),
                    "endpoint credential source",
                    RefusalRule.BINDING,
                    "Authentication and credential source differ");
        }

        public static Builder builder(ConstructionBounds bounds) {
            return new Builder(require(bounds, "construction bounds", DEFAULT));
        }

        public EndpointRegistration registration() {
            return registration;
        }

        public Optional<CredentialSource> credentials() {
            return credentials;
        }

        public List<ReceptionLimits> receptionProfiles() {
            return receptionProfiles;
        }

        public int maximumHeaderCount() {
            return maximumHeaderCount;
        }

        public int maximumHeaderBytes() {
            return maximumHeaderBytes;
        }

        public Optional<SSLContext> tlsContext() {
            return tlsContext;
        }

        public Optional<SlotRegistration> slotRegistration() {
            return slotRegistration;
        }

        @NotApi
        public static final class Builder {

            private final BuilderLifecycle lifecycle = new BuilderLifecycle();
            private final ConstructionBounds bounds;
            private @Nullable EndpointRegistration registration;
            private @Nullable CredentialSource credentials;
            private @Nullable List<ReceptionLimits> receptionProfiles;
            private @Nullable SSLContext tlsContext;
            private @Nullable SlotRegistration slotRegistration;

            private Builder(ConstructionBounds bounds) {
                this.bounds = bounds;
            }

            public Builder registration(EndpointRegistration value) {
                registration = require(value, "registration", DEFAULT);
                return this;
            }

            public Builder credentials(CredentialSource value) {
                credentials = require(value, "credentials", DEFAULT);
                return this;
            }

            public Builder receptionProfiles(List<ReceptionLimits> value) {
                receptionProfiles = require(value, "reception profiles", DEFAULT);
                return this;
            }

            public Builder tlsContext(SSLContext value) {
                tlsContext = require(value, "endpoint TLS context", DEFAULT);
                return this;
            }

            public Builder slotRegistration(SlotRegistration value) {
                slotRegistration = require(value, "slot registration", DEFAULT);
                return this;
            }

            public Endpoint build() {
                lifecycle.consume(DEFAULT, "endpoint");
                return new Endpoint(this);
            }
        }
    }

    public static final class TraceContext {

        private final String traceparent;
        private final Optional<String> tracestate;

        private TraceContext(Builder builder) {
            traceparent = validatedTraceHeaderValue(builder.traceparent, builder.bounds, "traceparent");
            tracestate = Optional.ofNullable(builder.tracestate)
                    .map(value -> validatedTraceHeaderValue(value, builder.bounds, "tracestate"));
        }

        public static Builder builder(ConstructionBounds bounds) {
            return new Builder(require(bounds, "construction bounds", DEFAULT));
        }

        @NotApi
        public String traceparent() {
            return traceparent;
        }

        @NotApi
        public Optional<String> tracestate() {
            return tracestate;
        }

        public static final class Builder {

            private final BuilderLifecycle lifecycle = new BuilderLifecycle();
            private final ConstructionBounds bounds;
            private @Nullable String traceparent;
            private @Nullable String tracestate;

            private Builder(ConstructionBounds bounds) {
                this.bounds = bounds;
            }

            public Builder traceparent(String value) {
                traceparent = require(value, "traceparent", DEFAULT);
                return this;
            }

            public Builder tracestate(String value) {
                tracestate = require(value, "tracestate", DEFAULT);
                return this;
            }

            public TraceContext build() {
                lifecycle.consume(DEFAULT, "trace context");
                return new TraceContext(this);
            }
        }
    }

    @NotApi
    public static final class Builder {

        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private final ConstructionBounds bounds;
        private @Nullable List<Endpoint> endpoints;
        private @Nullable SendCapacityPool capacity;
        private @Nullable LargeResponsePermits largeResponsePermits;
        private @Nullable InstantSource utc;
        private @Nullable LongSupplier monotonicTime;
        private @Nullable ScheduledExecutorService scheduler;
        private @Nullable SlotCoordinator slotCoordinator;
        private @Nullable FirstWriteObservation firstWriteObservation;
        private @Nullable TraceContextSource traceContextSource;
        private @Nullable CallPolicy<?, ?> callPolicy;

        private Builder(ConstructionBounds bounds) {
            this.bounds = bounds;
        }

        public Builder endpoints(List<Endpoint> value) {
            endpoints = require(value, "endpoints", DEFAULT);
            return this;
        }

        public Builder capacity(SendCapacityPool value) {
            capacity = require(value, "capacity", DEFAULT);
            return this;
        }

        public Builder largeResponsePermits(LargeResponsePermits value) {
            largeResponsePermits = require(value, "large response permits", DEFAULT);
            return this;
        }

        public Builder utc(InstantSource value) {
            utc = require(value, "UTC clock", DEFAULT);
            return this;
        }

        public Builder monotonicTime(LongSupplier value) {
            monotonicTime = require(value, "monotonic time", DEFAULT);
            return this;
        }

        public Builder scheduler(ScheduledExecutorService value) {
            scheduler = require(value, "scheduler", DEFAULT);
            return this;
        }

        public Builder slotCoordinator(SlotCoordinator value) {
            slotCoordinator = require(value, "slot coordinator", DEFAULT);
            return this;
        }

        public Builder firstWriteObservation(FirstWriteObservation value) {
            firstWriteObservation = require(value, "first write observation", DEFAULT);
            return this;
        }

        public Builder traceContextSource(TraceContextSource value) {
            traceContextSource = require(value, "trace context source", DEFAULT);
            return this;
        }

        public Builder callPolicy(CallPolicy<?, ?> value) {
            callPolicy = require(value, "call policy", DEFAULT);
            return this;
        }

        public TransportConfiguration build() {
            lifecycle.consume(DEFAULT, "transport configuration");
            return new TransportConfiguration(this);
        }
    }
}
