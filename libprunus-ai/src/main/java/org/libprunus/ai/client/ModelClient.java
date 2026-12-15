package org.libprunus.ai.client;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.UnaryOperator;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.admission.LargeResponsePermits;
import org.libprunus.ai.admission.SendCapacityPool;
import org.libprunus.ai.admission.SlotCoordinator;
import org.libprunus.ai.batch.BatchAttemptAuthority;
import org.libprunus.ai.batch.BatchClient;
import org.libprunus.ai.batch.BatchClientAssembly;
import org.libprunus.ai.batch.BatchManifest;
import org.libprunus.ai.batch.BatchMember;
import org.libprunus.ai.batch.BatchReadAuthority;
import org.libprunus.ai.catalog.ModelCatalog;
import org.libprunus.ai.catalog.ModelRegistration;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.CacheDomain;
import org.libprunus.ai.identity.CredentialSourceId;
import org.libprunus.ai.identity.EndpointId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.protocol.CallPolicy;
import org.libprunus.ai.protocol.ProtocolCompiler;
import org.libprunus.ai.protocol.ProtocolProvider;
import org.libprunus.ai.protocol.ProtocolProvider.ConfigurationRefusal;
import org.libprunus.ai.protocol.ProtocolTransport;
import org.libprunus.ai.protocol.TransportConfiguration;
import org.libprunus.ai.protocol.VerifiedDirectRoute;
import org.libprunus.ai.request.CallRequest;
import org.libprunus.ai.request.CommittedHistory;
import org.libprunus.ai.request.FunctionTool;
import org.libprunus.ai.request.InstructionBindings;
import org.libprunus.ai.request.RequestAnnotator;
import org.libprunus.ai.request.ToolResult;
import org.libprunus.ai.routing.EndpointRegistration;
import org.libprunus.ai.routing.FirstWriteObservation;
import org.libprunus.ai.routing.SlotRegistration;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.core.credential.CredentialSource;

public final class ModelClient {
    private final AtomicBoolean draining = new AtomicBoolean();
    private final AtomicBoolean released = new AtomicBoolean();
    private final ModelCatalog catalog;
    private final CallPreparation preparation;
    private final ProtocolTransport transport;
    private final CallSender sender;
    private final ExecutorService observers;
    private final Optional<BatchClient> batches;

    private ModelClient(
            Assembly assembly, ProtocolTransport transport, Optional<BatchClient> batches, Clock clock, int capacity) {
        catalog = assembly.catalog;
        preparation = assembly.preparation;
        this.transport = transport;
        observers = Executors.newVirtualThreadPerTaskExecutor();
        sender = new CallSender(transport, clock, assembly.bounds, new ObservationDelivery(observers, capacity));
        this.batches = batches;
    }

    public static Builder builder() {
        return builder(PROFILE);
    }

    public static Builder builder(ConstructionBounds bounds) {
        return new Builder(ConstructionBounds.requireBounds(bounds));
    }

    public static org.libprunus.ai.catalog.AdapterVersion artifactVersion() {
        return ClientArtifacts.TRANSPORT.version();
    }

    public ModelCatalog catalog() {
        return catalog;
    }

    public Preparation prepare(CallRequest request) {
        return preparation.prepare(require(request, "call request", DEFAULT));
    }

    public Preparation reopen(CallRequest request) {
        return preparation.reopen(require(request, "original request", DEFAULT));
    }

    public CallResult send(FrozenCall call, SendOptions options) {
        return sender.send(preparation.owned(call), require(options, "send options", DEFAULT));
    }

    /** Prepares the bounded count request without sending, allocating an exchange or claiming generation. */
    public InputTokenCountPreparation prepareInputTokenCount(FrozenCall call) {
        return sender.prepareCount(preparation.owned(call));
    }

    /** Sends the adapter's prepared count on its own exchange without claiming generation. */
    public InputTokenCountResult countInputTokens(FrozenCall call, SendOptions options) {
        return sender.count(preparation.owned(call), require(options, "send options", DEFAULT));
    }

    public HistoryCommit commit(HistoryCommitRequest request) {
        require(request, "history commit", DEFAULT);
        return preparation.commit(request);
    }

    public Optional<Bytes> savePending(FrozenCall call, CallResult result) {
        return preparation.savePending(call, result);
    }

    public HistoryCommit commitPending(
            Bytes snapshot, HistoryRecoveryAuthority authority, List<ToolResult> tools, List<FunctionTool> functions) {
        return preparation.commitPending(snapshot, authority, tools, functions);
    }

    public Optional<CommittedHistory.View> describe(CommittedHistory history, Optional<Bytes> source) {
        return preparation.histories().describe(history, source);
    }

    public HistoryCommit select(CommittedHistory.Selection selection) {
        return preparation
                .histories()
                .select(selection)
                .<HistoryCommit>map(HistoryCommit.Committed::new)
                .orElseGet(
                        () -> new HistoryCommit.Refused(PreparationProblem.HISTORY_UNAVAILABLE, HistoryRefusal.PRIOR));
    }

    public Bytes saveHistory(CommittedHistory history) {
        return preparation.saveHistory(history);
    }

    public HistoryRestoration restoreHistory(Bytes snapshot, HistoryRecoveryAuthority authority) {
        return preparation.restoreHistory(
                require(snapshot, "history snapshot", DEFAULT),
                require(authority, "history recovery authority", DEFAULT));
    }

    public DecodingRestoration restoreDecoding(DecodingRestoreRequest request) {
        return preparation.restore(require(request, "decoding restore request", DEFAULT));
    }

    public BatchClient batches() {
        return batches.orElseThrow(() ->
                DEFAULT.invalid(RefusalRule.NOT_CONFIGURED, "batch authorities", "Batch authorities are required"));
    }

    public Optional<PreparedDecoding> batchDecoding(BatchManifest manifest, BatchMember member) {
        return PreparedDecoding.batch(manifest, member);
    }

    public void shutdown() {
        if (!draining.compareAndSet(false, true)) {
            return;
        }
        sender.stopAdmission();
        try {
            transport.shutdown();
        } finally {
            observers.shutdown();
            if (!isTerminated()) {
                Thread.startVirtualThread(this::releaseWhenDrained);
            }
        }
    }

    private void releaseWhenDrained() {
        try {
            awaitTermination(Duration.ofNanos(Long.MAX_VALUE));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    public CloseOutcome awaitTermination(Duration timeout) throws InterruptedException {
        long started = System.nanoTime();
        if (!transport.awaitTermination(timeout)) {
            return CloseOutcome.TIMED_OUT;
        }
        long remaining = Math.max(0L, TimeUnit.NANOSECONDS.convert(timeout) - (System.nanoTime() - started));
        if (!observers.awaitTermination(remaining, TimeUnit.NANOSECONDS)) {
            return CloseOutcome.TIMED_OUT;
        }
        releasePool();
        return CloseOutcome.TERMINATED;
    }

    private void releasePool() {
        if (released.compareAndSet(false, true)) {
            ResponsePool.releaseClient();
        }
    }

    public boolean isTerminated() {
        if (!transport.isTerminated() || !observers.isTerminated()) {
            return false;
        }
        releasePool();
        return true;
    }

    private record Assembly(
            ModelCatalog catalog,
            CallPreparation preparation,
            ProtocolCompiler.CompiledProtocols protocols,
            ConstructionBounds bounds) {}

    public static final class Builder {
        private final ConstructionBounds bounds;
        private final ClientModels models;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private final Map<EndpointId, EndpointRegistration> endpoints = new LinkedHashMap<>();
        private final Map<CredentialSourceId, CredentialSource> sources = new HashMap<>();
        private final Map<CacheDomain, UnaryOperator<Bytes>> digests = new HashMap<>();
        private final Map<EndpointId, SSLContext> tlsContexts = new HashMap<>();
        private final Map<EndpointId, SlotRegistration> slotRegistrations = new HashMap<>();
        private @Nullable SlotCoordinator slotCoordinator;
        private TransportConfiguration.@Nullable TraceContextSource traceContextSource;
        private @Nullable CallPolicy<?, ?> callPolicy;
        private @Nullable InstructionBindings instructions;
        private @Nullable LargeResponsePermits permits;
        private @Nullable BatchAttemptAuthority attempts;
        private @Nullable BatchReadAuthority reads;
        private VerifiedDirectRoute.@Nullable Deployment directRoutes;
        private @Nullable FirstWriteObservation firstWrite;
        private RequestAnnotator annotator = RequestAnnotator.none();
        private long responseThreshold;
        private int responseCapacity = 1;
        private int capacity;
        private int frozenRequestBytes = Bytes.MAXIMUM_SIZE;

        private Builder(ConstructionBounds bounds) {
            this.bounds = bounds;
            models = new ClientModels(bounds);
        }

        public Builder endpoint(EndpointRegistration value) {
            put(endpoints, require(value, "endpoint", DEFAULT).destination().endpoint(), value, "endpoint");
            return this;
        }

        public Builder model(ModelRegistration value) {
            models.model(value);
            return this;
        }

        public Builder pinnedModel(ModelRegistration value) {
            models.pinnedModel(value);
            return this;
        }

        public Builder protocol(ProtocolProvider provider) {
            models.protocol(provider);
            return this;
        }

        public Builder instructions(InstructionBindings value) {
            instructions = require(value, "instruction manifest", DEFAULT);
            return this;
        }

        public Builder credentialSource(CredentialSourceId id, CredentialSource source) {
            put(
                    sources,
                    require(id, "credential source identity", DEFAULT),
                    require(source, "credential source", DEFAULT),
                    "credential source");
            return this;
        }

        public Builder tlsContext(EndpointId endpoint, SSLContext context) {
            assign(
                    tlsContexts,
                    require(endpoint, "endpoint", DEFAULT),
                    require(context, "endpoint TLS context", DEFAULT));
            return this;
        }

        public Builder slotRegistration(EndpointId endpoint, SlotRegistration registration) {
            assign(
                    slotRegistrations,
                    require(endpoint, "endpoint", DEFAULT),
                    require(registration, "slot registration", DEFAULT));
            return this;
        }

        public Builder slotCoordinator(SlotCoordinator value) {
            slotCoordinator = require(value, "slot coordinator", DEFAULT);
            return this;
        }

        public Builder traceContextSource(TransportConfiguration.TraceContextSource value) {
            traceContextSource = require(value, "trace context source", DEFAULT);
            return this;
        }

        public <C, F extends Enum<F> & CallPolicy.Field> Builder callPolicy(CallPolicy<C, F> value) {
            callPolicy = require(value, "call policy", DEFAULT);
            return this;
        }

        public Builder scopedDigest(CacheDomain domain, UnaryOperator<Bytes> operation) {
            put(
                    digests,
                    require(domain, "cache domain", DEFAULT),
                    require(operation, "digest operation", DEFAULT),
                    "digest domain");
            return this;
        }

        public Builder directRoutes(VerifiedDirectRoute.Deployment value) {
            directRoutes = require(value, "direct deployment", DEFAULT);
            return this;
        }

        public Builder firstWriteObservation(FirstWriteObservation value) {
            firstWrite = require(value, "first write observation", DEFAULT);
            return this;
        }

        public Builder requestAnnotator(RequestAnnotator value) {
            annotator = require(value, "request annotator", DEFAULT);
            return this;
        }

        public Builder responsePool(long thresholdBytes, int permits) {
            if (thresholdBytes <= 0 || permits <= 0) {
                throw new ConfigurationRefusal(ConfigurationRefusal.Reason.RESPONSE_LIMITS);
            }
            responseThreshold = thresholdBytes;
            responseCapacity = permits;
            return this;
        }

        public Builder largeResponsePermits(LargeResponsePermits value) {
            permits = require(value, "large response permits", DEFAULT);
            return this;
        }

        public Builder frozenRequestBytes(int value) {
            DEFAULT.requirePositive(value, "frozen request bytes");
            if (value > Bytes.MAXIMUM_SIZE) {
                throw DEFAULT.invalid(
                        RefusalRule.LIMIT_EXCEEDED,
                        "frozen request bytes",
                        "Frozen request exceeds representation limit");
            }
            frozenRequestBytes = value;
            return this;
        }

        public Builder maximumConcurrentExchanges(int value) {
            DEFAULT.requirePositive(value, "exchange capacity");
            capacity = value;
            return this;
        }

        public Builder batchAttempts(BatchAttemptAuthority value) {
            attempts = require(value, "batch attempt authority", DEFAULT);
            return this;
        }

        public Builder batchReads(BatchReadAuthority value) {
            reads = require(value, "batch read authority", DEFAULT);
            return this;
        }

        public ModelClient build() {
            lifecycle.consume(DEFAULT, "model client");
            if (permits != null && responseThreshold != 0) {
                throw new ConfigurationRefusal(ConfigurationRefusal.Reason.CONFLICTING_POOL);
            }
            var installed = require(instructions, "instruction manifest", DEFAULT);
            DEFAULT.requirePositive(capacity, "exchange capacity");
            if ((attempts == null) != (reads == null)) {
                throw DEFAULT.invalid(RefusalRule.PAIR, "batch authorities", "Both batch authorities are required");
            }
            var assembly = compile(installed);
            var factory = ClientArtifacts.transport();
            var pool =
                    ResponsePool.acquireForClient(models.registrations(), permits, responseThreshold, responseCapacity);
            try {
                return open(assembly, factory, pool);
            } catch (RuntimeException | Error failure) {
                ResponsePool.releaseClient();
                throw failure;
            }
        }

        private ModelClient open(
                Assembly assembly,
                org.libprunus.ai.protocol.ProtocolTransportFactory factory,
                LargeResponsePermits pool) {
            var clock = Clock.systemUTC();
            var scheduler = Executors.newSingleThreadScheduledExecutor();
            TransportConfiguration configured;
            try {
                var configuration = TransportConfiguration.builder(bounds)
                        .endpoints(
                                new EndpointBindings(bounds, models, endpoints, sources, tlsContexts, slotRegistrations)
                                        .bind())
                        .capacity(SendCapacityPool.create(capacity))
                        .largeResponsePermits(pool)
                        .utc(clock)
                        .monotonicTime(System::nanoTime)
                        .scheduler(scheduler);
                if (firstWrite != null) {
                    configuration.firstWriteObservation(firstWrite);
                }
                if (slotCoordinator != null) {
                    configuration.slotCoordinator(slotCoordinator);
                }
                if (traceContextSource != null) {
                    configuration.traceContextSource(traceContextSource);
                }
                if (callPolicy != null) {
                    configuration.callPolicy(callPolicy);
                }
                configured = configuration.build();
            } catch (RuntimeException | Error failure) {
                scheduler.shutdownNow();
                throw failure;
            }
            var opened = require(factory.open(configured), "protocol transport", DEFAULT);
            try {
                var batches = attempts != null && reads != null
                        ? Optional.of(new BatchClientAssembly(
                                        assembly.catalog,
                                        assembly.protocols,
                                        configured,
                                        opened,
                                        new BatchClientAssembly.Authorities(attempts, reads),
                                        clock)
                                .open())
                        : Optional.<BatchClient>empty();
                return new ModelClient(assembly, opened, batches, clock, capacity);
            } catch (RuntimeException | Error failure) {
                opened.close();
                throw failure;
            }
        }

        private Assembly compile(InstructionBindings installed) {
            var compiled = models.compile(endpoints, Optional.ofNullable(directRoutes));
            var catalog = models.catalog(compiled);
            return new Assembly(
                    catalog,
                    new CallPreparation(
                            catalog, compiled.plans(), installed, digests, bounds, frozenRequestBytes, annotator),
                    compiled.protocols(),
                    bounds);
        }

        private <K, V> void put(Map<K, V> map, K key, V value, String subject) {
            checkCount(map.size() + 1, subject);
            if (map.putIfAbsent(key, value) != null) {
                throw DEFAULT.invalid(RefusalRule.DUPLICATE, subject, "Registration must be unique");
            }
        }

        private <K, V> void assign(Map<K, V> map, K key, V value) {
            if (!map.containsKey(key)) {
                checkCount(map.size() + 1, "endpoint setting");
            }
            map.put(key, value);
        }

        private void checkCount(int count, String subject) {
            ConstructionBounds.requireItemCount(count, subject, bounds.items(), ConstructionBounds.ITEM_COUNT);
        }
    }
}
