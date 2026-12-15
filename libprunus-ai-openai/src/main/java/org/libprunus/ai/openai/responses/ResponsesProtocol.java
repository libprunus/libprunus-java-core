package org.libprunus.ai.openai.responses;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.libprunus.ai.admission.AdmissionOperation;
import org.libprunus.ai.catalog.AdapterIdentity;
import org.libprunus.ai.catalog.AdapterName;
import org.libprunus.ai.catalog.AdapterVersion;
import org.libprunus.ai.catalog.CacheBoundary;
import org.libprunus.ai.catalog.CacheMechanism;
import org.libprunus.ai.catalog.CacheProfile;
import org.libprunus.ai.catalog.CacheReuseControl;
import org.libprunus.ai.catalog.CacheUse;
import org.libprunus.ai.catalog.ModelRegistration;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.catalog.RetentionMechanism;
import org.libprunus.ai.catalog.RouteCacheRestrictions;
import org.libprunus.ai.catalog.RouteConstraints;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.identity.ProtocolId;
import org.libprunus.ai.openai.responses.ResponsesUsage.SearchBilling;
import org.libprunus.ai.protocol.BatchProtocol;
import org.libprunus.ai.protocol.CompiledBlockProjection;
import org.libprunus.ai.protocol.ProtocolPlan;
import org.libprunus.ai.protocol.ProtocolRegistration;
import org.libprunus.ai.protocol.PublishedProtocolProvider;
import org.libprunus.ai.protocol.RouteSupport;
import org.libprunus.ai.schema.Strictness;
import org.libprunus.ai.search.SearchMode;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;

@NotApi
public final class ResponsesProtocol implements PublishedProtocolProvider {
    public static final int TOOL_NAME_LIMIT = ResponsesBlockProjection.TOOL_NAME_LIMIT;

    private static final ResponsesProtocol INSTANCE = new ResponsesProtocol();
    private static final List<ProtocolId> PROTOCOLS =
            Stream.of(Policy.values()).map(policy -> policy.protocol).toList();
    private static final Set<AdmissionOperation> BATCH_OPERATIONS =
            Set.of(AdmissionOperation.UPLOAD, AdmissionOperation.FILE_CREATION);

    private ResponsesProtocol() {}

    public static ResponsesProtocol provider() {
        return INSTANCE;
    }

    @Override
    public AdapterIdentity artifact() {
        return Artifact.IDENTITY;
    }

    @Override
    public List<ProtocolId> protocols() {
        return PROTOCOLS;
    }

    @Override
    public ProtocolPlan compile(ProtocolRegistration registration) {
        return build(registration, Optional.empty(), Optional.empty());
    }

    public ProtocolPlan compile(ProtocolRegistration registration, BatchComposition batches) {
        return compile(registration, batches, Optional.empty());
    }

    public ProtocolPlan compile(
            ProtocolRegistration registration, BatchComposition batches, Optional<OperationRoute> defaultTierRoute) {
        return build(registration, Optional.of(batches), defaultTierRoute);
    }

    public static void requireDefaultTierRoute(ModelRegistration model, OperationRoute route) {
        if (Policy.BY_PROTOCOL.get(model.protocol()) != Policy.CLOUD
                || route.operation() != Operation.GENERATE
                || route.delivery() != Delivery.STREAM
                || !model.routes().containsKey(route)) {
            throw new IllegalArgumentException("Unsupported Responses service tier route");
        }
    }

    private ProtocolPlan build(
            ProtocolRegistration registration,
            Optional<BatchComposition> batches,
            Optional<OperationRoute> defaultTierRoute) {
        registration.requireProtocolField("Content-Type");
        var model = registration.model();
        var policy = Policy.BY_PROTOCOL.get(model.protocol());
        if (policy == null
                || !model.reasoning().protectedBlocks().isEmpty()
                || model.processing().stream()
                        .anyMatch(profile -> !profile.resources().physical().isEmpty())) {
            throw new IllegalArgumentException("Unsupported Responses profile");
        }
        defaultTierRoute.ifPresent(route -> requireDefaultTierRoute(model, route));
        var plan = ProtocolPlan.builder(registration, Artifact.IDENTITY)
                .toolNameLimit(ResponsesBlockProjection.TOOL_NAME_LIMIT)
                .batchOperations(
                        batches.isPresent()
                                        && model.routes().keySet().stream()
                                                .anyMatch(route -> route.delivery() == Delivery.BATCH)
                                ? BATCH_OPERATIONS
                                : Set.of());
        model.routes().forEach((route, facts) -> {
            if (route.operation() != Operation.GENERATE
                    || route.delivery() == Delivery.BATCH && (!policy.admitsBatch() || batches.isEmpty())) {
                throw new IllegalArgumentException("Unsupported Responses route");
            }
            var retention = facts.retention().mechanisms();
            if (!retention.keySet().containsAll(policy.requiredRetention)
                    || model.toolsAndOutput().strictness().contains(Strictness.STRICT)
                            && !retention.containsKey(RetentionMechanism.GRAMMAR_CACHE)) {
                throw new IllegalArgumentException("Missing Responses retention facts");
            }
            long budget = facts.transport().encodedRequestBytes();
            if (budget > Bytes.MAXIMUM_SIZE) {
                throw new IllegalArgumentException("Responses request exceeds the JSON budget");
            }
            var blocks = new ResponsesBlockProjection(Math.toIntExact(budget));
            CompiledBlockProjection projection = route.delivery() == Delivery.BATCH
                    ? blocks
                    : new ResponsesCallProjection(
                            blocks,
                            new ResponsesCallProjection.Policy(
                                    policy.countShape, defaultTierRoute.filter(route::equals)));
            plan.routeSupport(route, policy.support(registration, facts))
                    .projection(route, projection)
                    .decoder(
                            route,
                            exchange -> route.delivery() == Delivery.STREAM
                                    ? new ResponsesStreamDecoder(
                                            exchange, projection, model.remoteModel(), policy.searchBilling)
                                    : new ResponsesDecoder(
                                            exchange, projection, model.remoteModel(), policy.searchBilling));
            if (route.delivery() == Delivery.BATCH) {
                var members = new ResponsesMemberRequests(
                        ResponsesRequest.Basis.forMembers(model, route, blocks, Math.toIntExact(budget)));
                plan.batchProtocol(route, batches.orElseThrow().protocol(facts, members));
            }
        });
        return plan.build();
    }

    private enum Policy {
        CLOUD(
                new ProtocolId("openai-responses"),
                Set.of(RetentionMechanism.STORED_RESPONSE, RetentionMechanism.PROMPT_CACHE),
                SearchBilling.VERIFIED_PER_REQUEST,
                ResponsesCountInput.Shape.PROJECTED) {
            private static final Set<SearchMode> SEARCH = Set.of(SearchMode.NETWORK, SearchMode.OFFLINE);

            @Override
            boolean admitsBatch() {
                return true;
            }

            @Override
            RouteSupport support(ProtocolRegistration registration, RouteConstraints facts) {
                var automatic = CacheProfile.builder()
                        .mechanism(CacheMechanism.AUTOMATIC)
                        .domain(registration.endpoint().cacheDomain())
                        .allowedUses(Set.of(CacheUse.REUSE, CacheUse.DISABLED))
                        .reuseControls(Set.of(CacheReuseControl.OPTIMIZATION_KEY, CacheReuseControl.AUTOMATIC))
                        .boundaries(Set.of(CacheBoundary.BASE))
                        .clearControls(Set.of())
                        .build();
                return RouteSupport.builder()
                        .encodableSearchModes(SEARCH)
                        .forcedSearchModes(SEARCH)
                        .cache(new RouteCacheRestrictions(automatic.allowedUses(), Set.of(automatic)))
                        .build();
            }
        },
        LOCAL(
                new ProtocolId("llama-cpp-responses"),
                Set.of(),
                SearchBilling.UNVERIFIED,
                ResponsesCountInput.Shape.UNCHANGED) {
            @Override
            boolean admitsBatch() {
                return false;
            }

            @Override
            RouteSupport support(ProtocolRegistration registration, RouteConstraints facts) {
                return RouteSupport.builder()
                        .encodableSearchModes(
                                registration.model().search().domains().keySet())
                        .forcedSearchModes(Set.of())
                        .cache(new RouteCacheRestrictions(
                                facts.cache().allowedUses(), facts.cache().profiles()))
                        .build();
            }
        };

        private static final Map<ProtocolId, Policy> BY_PROTOCOL =
                Stream.of(values()).collect(Collectors.toUnmodifiableMap(policy -> policy.protocol, policy -> policy));

        private final ProtocolId protocol;
        private final Set<RetentionMechanism> requiredRetention;
        private final SearchBilling searchBilling;
        private final ResponsesCountInput.Shape countShape;

        Policy(
                ProtocolId protocol,
                Set<RetentionMechanism> requiredRetention,
                SearchBilling searchBilling,
                ResponsesCountInput.Shape countShape) {
            this.protocol = protocol;
            this.requiredRetention = requiredRetention;
            this.searchBilling = searchBilling;
            this.countShape = countShape;
        }

        abstract boolean admitsBatch();

        abstract RouteSupport support(ProtocolRegistration registration, RouteConstraints facts);
    }

    @FunctionalInterface
    public interface BatchComposition {
        BatchProtocol protocol(RouteConstraints facts, ResponsesMemberRequests members);
    }

    private static final class Artifact {
        private static final AdapterIdentity IDENTITY = read();

        private static AdapterIdentity read() {
            var properties = new Properties();
            try (var stream = ResponsesProtocol.class.getResourceAsStream("artifact.properties")) {
                properties.load(Objects.requireNonNull(stream, "Missing Responses artifact metadata"));
            } catch (IOException failure) {
                throw new IllegalStateException("Unreadable Responses artifact metadata");
            }
            return new AdapterIdentity(
                    new AdapterName(Objects.requireNonNull(properties.getProperty("name"))),
                    new AdapterVersion(Objects.requireNonNull(properties.getProperty("version"))));
        }
    }
}
