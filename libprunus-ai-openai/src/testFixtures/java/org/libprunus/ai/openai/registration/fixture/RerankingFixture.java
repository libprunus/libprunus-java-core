package org.libprunus.ai.openai.registration.fixture;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.libprunus.ai.catalog.CacheMechanism;
import org.libprunus.ai.catalog.CacheProfile;
import org.libprunus.ai.catalog.CacheUse;
import org.libprunus.ai.catalog.CapabilityScope;
import org.libprunus.ai.catalog.ModelRegistration;
import org.libprunus.ai.catalog.OperationCapabilities;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.catalog.ProcessingProfile;
import org.libprunus.ai.catalog.ReasoningCapabilities;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.catalog.Reconciliation;
import org.libprunus.ai.catalog.ReconciliationStart;
import org.libprunus.ai.catalog.RegionCoverage;
import org.libprunus.ai.catalog.RegionId;
import org.libprunus.ai.catalog.Residency;
import org.libprunus.ai.catalog.ResidencyPolicy;
import org.libprunus.ai.catalog.ResourceConstraints;
import org.libprunus.ai.catalog.ResourceKind;
import org.libprunus.ai.catalog.ResourceLimit;
import org.libprunus.ai.catalog.ResourceUnit;
import org.libprunus.ai.catalog.RetentionPolicy;
import org.libprunus.ai.catalog.RouteCacheRestrictions;
import org.libprunus.ai.catalog.RouteConstraints;
import org.libprunus.ai.catalog.SearchCapabilities;
import org.libprunus.ai.catalog.ToolCount;
import org.libprunus.ai.catalog.ToolOutputCapabilities;
import org.libprunus.ai.catalog.TransportLimits;
import org.libprunus.ai.identity.AccountId;
import org.libprunus.ai.identity.CacheDomain;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.DescriptorId;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.EndpointId;
import org.libprunus.ai.identity.ModelIdentity;
import org.libprunus.ai.identity.ModelKey;
import org.libprunus.ai.identity.ModelRevision;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.identity.ProcessingId;
import org.libprunus.ai.identity.ProtocolId;
import org.libprunus.ai.identity.ReceiverId;
import org.libprunus.ai.identity.ToolNamingRuleId;

public final class RerankingFixture {
    public static final int LIMIT = 8192;
    public static final String MODEL = "local-ranker";
    public static final OperationRoute ROUTE =
            new OperationRoute(Operation.RERANK, Delivery.SINGLE, new ProcessingId("local"));
    public static final CacheDomain DOMAIN = new CacheDomain("local-cache");
    public static final DestinationBinding DESTINATION =
            new DestinationBinding(new EndpointId("rank"), new ReceiverId("receiver"), new AccountId("account"));

    private RerankingFixture() {}

    public static ModelRegistration model() {
        var cache = CacheProfile.builder()
                .domain(DOMAIN)
                .mechanism(CacheMechanism.DISABLED_EXPLICIT)
                .allowedUses(Set.of(CacheUse.DISABLED))
                .boundaries(Set.of())
                .clearControls(Set.of())
                .reuseControls(Set.of())
                .build();
        var regions = new RegionCoverage(Set.of(new RegionId("local")), Residency.PINNED_REGION);
        var limit = new ResourceLimit(
                ResourceKind.INPUT, LIMIT, ResourceUnit.BYTES, new CapabilityScope(ROUTE, Optional.empty()));
        var processing = ProcessingProfile.builder()
                .id(ROUTE.processing())
                .cache(cache)
                .resources(ResourceConstraints.builder()
                        .limits(List.of(limit))
                        .physical(List.of())
                        .build())
                .residency(ResidencyPolicy.builder()
                        .endpoint(DESTINATION.endpoint())
                        .processing(ROUTE.processing())
                        .processingRegions(regions)
                        .retentionRegions(regions)
                        .build())
                .reconciliation(new Reconciliation(Duration.ofMinutes(1), ReconciliationStart.SENT_COMMIT))
                .build();
        var facts = RouteConstraints.builder()
                .cache(new RouteCacheRestrictions(cache.allowedUses(), Set.of(cache)))
                .retention(RetentionPolicy.builder().mechanisms(Map.of()).build())
                .transport(new TransportLimits(
                        LIMIT,
                        ReceptionLimits.builder().recordBytes(LIMIT).records(1).build()))
                .build();
        return ModelRegistration.builder()
                .identity(
                        new ModelIdentity(new ModelKey("rank"), new ModelRevision("pinned"), new DescriptorId("local")))
                .endpoint(DESTINATION.endpoint())
                .displayName("Reranker")
                .protocol(new ProtocolId("llama-cpp-rerank"))
                .remoteModel(MODEL)
                .namingRule(new ToolNamingRuleId("names"))
                .operations(new OperationCapabilities(Map.of(Operation.RERANK, Set.of(Delivery.SINGLE))))
                .toolsAndOutput(ToolOutputCapabilities.builder()
                        .tools(Set.of(ToolCount.NONE))
                        .answers(Set.of())
                        .strictness(Set.of())
                        .schema(Set.of())
                        .media(Set.of())
                        .build())
                .search(SearchCapabilities.builder()
                        .domains(Map.of())
                        .canForceSearch(false)
                        .build())
                .reasoning(ReasoningCapabilities.builder()
                        .efforts(Set.of())
                        .mayOmit(true)
                        .summaries(false)
                        .protectedBlocks(List.of())
                        .build())
                .processing(List.of(processing))
                .routes(Map.of(ROUTE, facts))
                .build();
    }
}
