package org.libprunus.ai.openai.responses.fixture;

import java.net.URI;
import java.time.Duration;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.libprunus.ai.catalog.AnswerKind;
import org.libprunus.ai.catalog.BatchLimits;
import org.libprunus.ai.catalog.CacheBoundary;
import org.libprunus.ai.catalog.CacheMechanism;
import org.libprunus.ai.catalog.CacheProfile;
import org.libprunus.ai.catalog.CacheReuseControl;
import org.libprunus.ai.catalog.CacheUse;
import org.libprunus.ai.catalog.CapabilityScope;
import org.libprunus.ai.catalog.MediaKind;
import org.libprunus.ai.catalog.ModelRegistration;
import org.libprunus.ai.catalog.OperationCapabilities;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.catalog.PhysicalResourceConstraint;
import org.libprunus.ai.catalog.ProcessingProfile;
import org.libprunus.ai.catalog.ProtectedBlockConstraint;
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
import org.libprunus.ai.catalog.RetentionBounds;
import org.libprunus.ai.catalog.RetentionMechanism;
import org.libprunus.ai.catalog.RetentionPolicy;
import org.libprunus.ai.catalog.RouteCacheRestrictions;
import org.libprunus.ai.catalog.RouteConstraints;
import org.libprunus.ai.catalog.SchemaFeature;
import org.libprunus.ai.catalog.SearchCapabilities;
import org.libprunus.ai.catalog.ToolCount;
import org.libprunus.ai.catalog.ToolOutputCapabilities;
import org.libprunus.ai.catalog.TransportLimits;
import org.libprunus.ai.identity.CacheDomain;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.DescriptorId;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.ModelIdentity;
import org.libprunus.ai.identity.ModelKey;
import org.libprunus.ai.identity.ModelRevision;
import org.libprunus.ai.identity.ProtocolId;
import org.libprunus.ai.identity.QuotaDomain;
import org.libprunus.ai.identity.SendDomain;
import org.libprunus.ai.identity.ToolNamingRuleId;
import org.libprunus.ai.protocol.ProtocolRegistration;
import org.libprunus.ai.reasoning.ReasoningEffort;
import org.libprunus.ai.routing.CacheIsolation;
import org.libprunus.ai.routing.EndpointAuthentication;
import org.libprunus.ai.routing.EndpointRegistration;
import org.libprunus.ai.routing.ProxyTarget;
import org.libprunus.ai.schema.Strictness;
import org.libprunus.ai.search.SearchDomains;
import org.libprunus.ai.search.SearchMode;

public final class ResponsesRegistration {
    public static final String REMOTE_MODEL = "model-alpha";

    private static final CacheDomain CACHE_DOMAIN = new CacheDomain("automatic");

    public URI origin = URI.create("https://api.openai.com");
    public Optional<RetentionMechanism> omitted = Optional.empty();
    public boolean forcedSearch;
    public Optional<Boolean> offlineSearch = Optional.empty();
    public Map<SearchMode, SearchDomains> searchDomains = Map.of();
    public Set<SchemaFeature> schemaFeatures = EnumSet.allOf(SchemaFeature.class);
    public boolean summaries;
    public Set<AnswerKind> answers = EnumSet.allOf(AnswerKind.class);
    public Set<MediaKind> media = Set.of();
    public ProtocolId protocol = new ProtocolId("openai-responses");
    public Set<ToolCount> tools = EnumSet.allOf(ToolCount.class);
    public Set<Strictness> strictness = EnumSet.allOf(Strictness.class);
    public boolean mayOmit = true;
    public List<ProtectedBlockConstraint> protectedBlocks = List.of();
    public List<PhysicalResourceConstraint> physical = List.of();
    public List<CacheProfile> routeCaches = List.of();
    public Optional<CacheProfile> processingCache = Optional.empty();
    public long transportBytes = 8192L;
    public Optional<ProxyTarget> proxy = Optional.empty();

    public EndpointRegistration endpoint(DestinationBinding destination) {
        var builder = EndpointRegistration.builder()
                .authentication(EndpointAuthentication.none())
                .destination(destination)
                .origin(origin)
                .region("region")
                .sendDomain(new SendDomain("send"))
                .quotaDomain(new QuotaDomain("quota"))
                .cacheDomain(CACHE_DOMAIN)
                .isolation(CacheIsolation.SHARED)
                .connectTimeout(Duration.ofSeconds(1));
        proxy.ifPresent(builder::proxy);
        return builder.build();
    }

    public ProtocolRegistration build(
            OperationRoute route, String model, DestinationBinding destination, ReceptionLimits reception) {
        var cache = CacheProfile.builder()
                .mechanism(CacheMechanism.AUTOMATIC)
                .domain(CACHE_DOMAIN)
                .allowedUses(Set.of(CacheUse.REUSE))
                .boundaries(Set.of(CacheBoundary.BASE))
                .reuseControls(Set.of(CacheReuseControl.OPTIMIZATION_KEY))
                .clearControls(Set.of())
                .build();
        var regions = new RegionCoverage(Set.of(new RegionId("region")), Residency.PINNED_REGION);
        var processing = ProcessingProfile.builder()
                .id(route.processing())
                .cache(processingCache.orElse(cache))
                .resources(ResourceConstraints.builder()
                        .limits(List.of(new ResourceLimit(
                                ResourceKind.INPUT,
                                8192L,
                                ResourceUnit.TOKENS,
                                new CapabilityScope(route, Optional.empty()))))
                        .physical(physical)
                        .build())
                .residency(ResidencyPolicy.builder()
                        .endpoint(destination.endpoint())
                        .processing(route.processing())
                        .processingRegions(regions)
                        .retentionRegions(regions)
                        .build())
                .reconciliation(new Reconciliation(Duration.ofMinutes(1), ReconciliationStart.SENT_COMMIT))
                .build();
        var bounds = RetentionBounds.builder()
                .minimumLife(Duration.ZERO)
                .maximumRetention(Duration.ofHours(1))
                .erasures(Set.of())
                .build();
        var mechanisms = new EnumMap<RetentionMechanism, RetentionBounds>(RetentionMechanism.class);
        for (var mechanism : List.of(
                RetentionMechanism.PROMPT_CACHE,
                RetentionMechanism.STORED_RESPONSE,
                RetentionMechanism.GRAMMAR_CACHE)) {
            mechanisms.put(mechanism, bounds);
        }
        if (route.delivery() == Delivery.BATCH) {
            mechanisms.put(RetentionMechanism.REMOTE_FILE, bounds);
        }
        omitted.ifPresent(mechanisms::remove);
        var constraints = RouteConstraints.builder()
                .retention(RetentionPolicy.builder().mechanisms(mechanisms).build())
                .transport(new TransportLimits(transportBytes, reception))
                .cache(
                        routeCaches.isEmpty()
                                ? new RouteCacheRestrictions(cache.allowedUses(), Set.of(cache))
                                : new RouteCacheRestrictions(
                                        routeCaches.stream()
                                                .flatMap(profile -> profile.allowedUses().stream())
                                                .collect(Collectors.toSet()),
                                        Set.copyOf(routeCaches)));
        if (route.delivery() == Delivery.BATCH) {
            constraints.batch(new BatchLimits(3, Duration.ofDays(1)));
        }
        var endpoint = endpoint(destination);
        var identity =
                new ModelIdentity(new ModelKey("catalog"), new ModelRevision("current"), new DescriptorId("edition"));
        var domains = new EnumMap<SearchMode, SearchDomains>(SearchMode.class);
        domains.put(SearchMode.NETWORK, new SearchDomains.All());
        if (offlineSearch.orElse(!forcedSearch)) {
            domains.put(SearchMode.OFFLINE, new SearchDomains.All());
        }
        if (!searchDomains.isEmpty()) {
            domains.clear();
            domains.putAll(searchDomains);
        }
        var registration = ModelRegistration.builder()
                .identity(identity)
                .displayName("Catalog")
                .endpoint(destination.endpoint())
                .protocol(protocol)
                .remoteModel(model)
                .namingRule(new ToolNamingRuleId("functions"))
                .operations(new OperationCapabilities(Map.of(route.operation(), Set.of(route.delivery()))))
                .toolsAndOutput(ToolOutputCapabilities.builder()
                        .tools(tools)
                        .answers(answers)
                        .strictness(strictness)
                        .schema(schemaFeatures)
                        .media(media)
                        .build())
                .search(SearchCapabilities.builder()
                        .domains(domains)
                        .canForceSearch(forcedSearch)
                        .build())
                .reasoning(ReasoningCapabilities.builder()
                        .efforts(Set.of(ReasoningEffort.NONE))
                        .mayOmit(mayOmit)
                        .summaries(summaries)
                        .protectedBlocks(protectedBlocks)
                        .build())
                .processing(List.of(processing))
                .routes(Map.of(route, constraints.build()))
                .build();
        return ProtocolRegistration.builder()
                .endpoint(endpoint)
                .model(registration)
                .build();
    }
}
