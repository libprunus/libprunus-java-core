package org.libprunus.ai.protocol;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.admission.AdmissionOperation;
import org.libprunus.ai.catalog.AdapterIdentity;
import org.libprunus.ai.catalog.CapabilityScope;
import org.libprunus.ai.catalog.InvocationKind;
import org.libprunus.ai.catalog.ModelDescription;
import org.libprunus.ai.catalog.ModelRegistration;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.catalog.ProcessingProfile;
import org.libprunus.ai.catalog.ResourceLimit;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.identity.ProcessingId;
import org.libprunus.ai.identity.ProtocolId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.request.AnswerFormat;
import org.libprunus.ai.request.CallRequest;
import org.libprunus.ai.request.Generation;
import org.libprunus.ai.request.InlineMedia;
import org.libprunus.ai.request.ReasoningRequest;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonLimits;

public final class ProtocolPlan {

    static final Set<AdmissionOperation> BATCH_CREATION_OPERATIONS =
            Set.of(AdmissionOperation.UPLOAD, AdmissionOperation.FILE_CREATION);

    private final ProtocolRegistration registration;
    private final AdapterIdentity adapter;
    private final int toolNameLimit;
    private final Set<AdmissionOperation> batchOperations;
    private final Map<OperationRoute, RouteSupport> routeSupport;
    private final Map<OperationRoute, CompiledBlockProjection> projections;
    private final Map<OperationRoute, ProtocolDecoderFactory> decoders;
    private final Map<OperationRoute, BatchProtocol> batchProtocols;
    private final Map<CapabilityScope, List<ResourceLimit>> limits;
    private final Set<CapabilityScope> physicallyRestricted;

    private ProtocolPlan(Builder builder) {
        registration = builder.registration;
        adapter = builder.adapter;
        toolNameLimit = builder.toolNameLimit;
        batchOperations = require(builder.batchOperations, "batch operations", DEFAULT, PLURAL);
        boolean hasBatchRoute =
                model().routes().keySet().stream().anyMatch(route -> route.delivery() == Delivery.BATCH);
        if (!batchOperations.isEmpty() && !hasBatchRoute) {
            throw DEFAULT.invalid(RefusalRule.CONSTRAINT, "batch operations", "Batch operations require a batch route");
        }
        int routes = model().routes().size();
        if (builder.projections.size() != routes || builder.decoders.size() != routes) {
            throw DEFAULT.invalid(
                    RefusalRule.CONSTRAINT,
                    "protocol plan",
                    "Protocol plan requires a projection and decoder for each route");
        }
        routeSupport = Map.copyOf(builder.routeSupport);
        projections = Map.copyOf(builder.projections);
        decoders = Map.copyOf(builder.decoders);
        batchProtocols = Map.copyOf(builder.batchProtocols);
        var profiles = profilesById(model());
        limits = indexLimits(model(), profiles);
        physicallyRestricted = indexPhysicalRestrictions(model(), profiles);
    }

    @NotApi
    public static Builder builder(ProtocolRegistration registration, AdapterIdentity adapter) {
        return new Builder(
                require(registration, "protocol registration", DEFAULT), require(adapter, "adapter identity", DEFAULT));
    }

    @NotApi
    public AdapterIdentity adapter() {
        return adapter;
    }

    @NotApi
    public ProtocolId protocol() {
        return model().protocol();
    }

    @NotApi
    public ModelRegistration model() {
        return registration.model();
    }

    @NotApi
    public ProtocolRegistration registration() {
        return registration;
    }

    @NotApi
    public ProtocolRegistration.Endpoint endpoint() {
        return registration.endpoint();
    }

    int toolNameLimit() {
        return toolNameLimit;
    }

    Set<AdmissionOperation> batchOperations() {
        return batchOperations;
    }

    @NotApi
    public Optional<BatchProtocol> batchProtocol(OperationRoute route) {
        return Optional.ofNullable(batchProtocols.get(require(route, "operation route", DEFAULT)));
    }

    public Optional<ModelDescription.Resources> resources(CapabilityScope scope) {
        var applicable = limits.get(require(scope, "capability scope", DEFAULT));
        if (applicable == null) {
            return Optional.empty();
        }
        return Optional.of(new ModelDescription.Resources(applicable, physicallyRestricted.contains(scope)));
    }

    @NotApi
    public List<ResourceLimit> limits(CapabilityScope scope) {
        return lookup(limits, scope, "capability scope");
    }

    @NotApi
    public boolean physicallyRestricted(CapabilityScope scope) {
        return physicallyRestricted.contains(require(scope, "capability scope", DEFAULT));
    }

    @NotApi
    public RouteSupport routeSupport(OperationRoute route) {
        return lookup(routeSupport, route, "route support");
    }

    @NotApi
    public CompiledBlockProjection projection(OperationRoute route) {
        return lookup(projections, route, "block projection");
    }

    public ProjectedRequest projectRequest(OperationRoute route, CallRequest request) {
        return switch (projectRequest(route, request, JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS)) {
            case ProjectedRequest projected -> projected;
            case ProjectionProblem problem ->
                throw switch (problem) {
                    case INVALID -> DEFAULT.invalid(RefusalRule.FORMAT, "call projection", "Invalid projected block");
                    case BINDING_MISMATCH ->
                        DEFAULT.invalid(
                                RefusalRule.BINDING, "call request", "Call request must match the projected route");
                    case TOO_LARGE ->
                        DEFAULT.invalid(
                                RefusalRule.LIMIT_EXCEEDED,
                                "call projection",
                                "Call projection exceeds the byte limit");
                };
        };
    }

    @NotApi
    public sealed interface Projection permits ProjectedRequest, ProjectionProblem {}

    @NotApi
    public enum ProjectionProblem implements Projection {
        BINDING_MISMATCH,
        INVALID,
        TOO_LARGE
    }

    @NotApi
    public Projection projectRequest(OperationRoute route, CallRequest request, int maximumBytes) {
        require(request, "call request", DEFAULT);
        var constraints = lookup(model().routes(), route, "operation route");
        if (!model().identity().equals(request.route().model())
                || !route.processing().equals(request.route().processing())
                || route.delivery() != request.route().delivery()
                || route.operation() != Operation.GENERATE
                || !(request.input() instanceof Generation generation)) {
            return ProjectionProblem.BINDING_MISMATCH;
        }
        int maximum = (int) Math.min(
                constraints.transport().encodedRequestBytes(),
                Math.min(maximumBytes, JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS));
        var blocks = new RequestBlocks(projection(route), maximum);
        return blocks.project(generation)
                .<Projection>map(problem -> problem)
                .orElseGet(() -> new ProjectedRequest(request, generation, blocks.freeze()));
    }

    @NotApi
    public sealed interface ProjectedBlock {

        @NotApi
        enum Kind {
            INSTRUCTION("instruction"),
            VERSION_CONTEXT("version-context"),
            RUN_INSTRUCTIONS("run-instructions"),
            SHARED("shared"),
            TURN("turn");

            private final String spelling;

            Kind(String spelling) {
                this.spelling = spelling;
            }

            public String spelling() {
                return spelling;
            }
        }

        @NotApi
        record Text(Kind kind, Bytes bytes) implements ProjectedBlock {}

        @NotApi
        record Media(InlineMedia value) implements ProjectedBlock {}
    }

    @NotApi
    public static final class ProjectedRequest implements Projection {

        private final CallRequest original;
        private final List<ProjectedBlock> blocks;
        private final AnswerFormat format;
        private final ReasoningRequest reasoning;
        private final int maximumOutputTokens;

        private ProjectedRequest(CallRequest original, Generation generation, List<ProjectedBlock> blocks) {
            this.original = original;
            this.blocks = blocks;
            format = generation.format();
            reasoning = generation.reasoning();
            maximumOutputTokens = generation.maximumOutputTokens();
        }

        public CallRequest original() {
            return original;
        }

        public List<ProjectedBlock> blocks() {
            return blocks;
        }

        public AnswerFormat format() {
            return format;
        }

        public ReasoningRequest reasoning() {
            return reasoning;
        }

        public int maximumOutputTokens() {
            return maximumOutputTokens;
        }
    }

    @NotApi
    public ProtocolDecoder openDecoder(ExchangeId exchange, OperationRoute route) {
        require(exchange, "exchange identity", DEFAULT);
        ProtocolDecoderFactory factory = lookup(decoders, route, "decoder factory");
        var reception =
                lookup(model().routes(), route, "operation route").transport().reception();
        DecodingExchange decoding =
                new DecodingExchange(exchange, route, endpoint().destination(), reception);
        ProtocolDecoder decoder;
        try {
            decoder = factory.open(decoding);
        } catch (RuntimeException failure) {
            throw DEFAULT.invalid(RefusalRule.FAILED, "protocol decoder", "Protocol decoder failed");
        }
        return require(decoder, "protocol decoder", DEFAULT);
    }

    private static <K, V> V lookup(Map<K, V> values, K key, String subject) {
        return require(values.get(require(key, subject, DEFAULT)), subject, DEFAULT);
    }

    private static Map<ProcessingId, ProcessingProfile> profilesById(ModelRegistration model) {
        Map<ProcessingId, ProcessingProfile> profiles =
                HashMap.newHashMap(model.processing().size());
        for (ProcessingProfile profile : model.processing()) {
            if (profiles.putIfAbsent(profile.id(), profile) != null) {
                throw DEFAULT.invalid(
                        RefusalRule.DUPLICATE, "processing profiles", "Processing profiles must be unique");
            }
        }
        return profiles;
    }

    private static Set<CapabilityScope> indexPhysicalRestrictions(
            ModelRegistration model, Map<ProcessingId, ProcessingProfile> profiles) {
        Set<CapabilityScope> restricted = new HashSet<>();
        for (OperationRoute route : model.routes().keySet()) {
            var physical = lookup(profiles, route.processing(), "route processing profile")
                    .resources()
                    .physical();
            var general = new CapabilityScope(route, Optional.empty());
            boolean routeWide = false;
            for (var constraint : physical) {
                routeWide |= constraint.scope().equals(general);
            }
            if (routeWide) {
                restricted.add(general);
            }
            for (InvocationKind invocation : InvocationKind.values()) {
                var scope = new CapabilityScope(route, Optional.of(invocation));
                boolean applies = routeWide;
                for (var constraint : physical) {
                    applies |= constraint.scope().equals(scope);
                }
                if (applies) {
                    restricted.add(scope);
                }
            }
        }
        return Set.copyOf(restricted);
    }

    private static Map<CapabilityScope, List<ResourceLimit>> indexLimits(
            ModelRegistration model, Map<ProcessingId, ProcessingProfile> profiles) {
        Map<CapabilityScope, List<ResourceLimit>> indexed = new HashMap<>();
        for (var routeFacts : model.routes().entrySet()) {
            OperationRoute route = routeFacts.getKey();
            ProcessingProfile profile = lookup(profiles, route.processing(), "route processing profile");
            ProtocolRouteChecks.checkProcessingCache(
                    profile.cache(), routeFacts.getValue().cache());
            List<ResourceLimit> registered = profile.resources().limits();
            CapabilityScope general = new CapabilityScope(route, Optional.empty());
            List<ResourceLimit> routeLimits = registered.stream()
                    .filter(limit -> limit.scope().equals(general))
                    .toList();
            indexed.put(general, routeLimits);
            for (InvocationKind invocation : InvocationKind.values()) {
                CapabilityScope scope = new CapabilityScope(route, Optional.of(invocation));
                List<ResourceLimit> applicable = new ArrayList<>(routeLimits);
                for (ResourceLimit limit : registered) {
                    if (limit.scope().equals(scope)) {
                        applicable.add(limit);
                    }
                }
                indexed.put(scope, List.copyOf(applicable));
            }
        }
        return Map.copyOf(indexed);
    }

    @NotApi
    public static final class Builder {

        private final ProtocolRegistration registration;
        private final AdapterIdentity adapter;
        private final BuilderLifecycle lifecycle = new BuilderLifecycle();
        private final Map<OperationRoute, RouteSupport> routeSupport = new HashMap<>();
        private final Map<OperationRoute, CompiledBlockProjection> projections = new HashMap<>();
        private final Map<OperationRoute, ProtocolDecoderFactory> decoders = new HashMap<>();
        private final Map<OperationRoute, BatchProtocol> batchProtocols = new HashMap<>();
        private int toolNameLimit;
        private @Nullable Set<AdmissionOperation> batchOperations;

        private Builder(ProtocolRegistration registration, AdapterIdentity adapter) {
            this.registration = registration;
            this.adapter = adapter;
        }

        public Builder toolNameLimit(int maximum) {
            toolNameLimit = maximum;
            return this;
        }

        public Builder batchOperations(Set<AdmissionOperation> operations) {
            String subject = "batch operations";
            requireItemCount(
                    require(operations, subject, DEFAULT).size(),
                    subject,
                    BATCH_CREATION_OPERATIONS.size(),
                    ITEM_COUNT);
            for (Object value : operations) {
                if (!(value instanceof AdmissionOperation operation)
                        || !BATCH_CREATION_OPERATIONS.contains(operation)) {
                    throw DEFAULT.invalid(
                            RefusalRule.CONSTRAINT, subject, "Batch operations must be supported creation operations");
                }
            }
            batchOperations = Set.copyOf(operations);
            return this;
        }

        public Builder routeSupport(OperationRoute route, RouteSupport support) {
            put(routeSupport, route, support, "route support");
            return this;
        }

        public Builder projection(OperationRoute route, CompiledBlockProjection projection) {
            put(projections, route, projection, "block projection");
            return this;
        }

        public Builder decoder(OperationRoute route, ProtocolDecoderFactory factory) {
            put(decoders, route, factory, "decoder factory");
            return this;
        }

        public Builder batchProtocol(OperationRoute route, BatchProtocol protocol) {
            put(batchProtocols, route, protocol, "batch protocol");
            return this;
        }

        public ProtocolPlan build() {
            lifecycle.consume(DEFAULT, "protocol plan");
            return new ProtocolPlan(this);
        }

        private <T> void put(Map<OperationRoute, T> values, OperationRoute route, T value, String subject) {
            require(route, "operation route", DEFAULT);
            if (!registration.model().routes().containsKey(route)) {
                throw DEFAULT.invalid(RefusalRule.CONSTRAINT, subject, "Operation route is not registered");
            }
            if (values.putIfAbsent(route, require(value, subject, DEFAULT)) != null) {
                throw DEFAULT.invalid(RefusalRule.DUPLICATE, subject, "Operation route already has compiled facts");
            }
        }
    }
}
