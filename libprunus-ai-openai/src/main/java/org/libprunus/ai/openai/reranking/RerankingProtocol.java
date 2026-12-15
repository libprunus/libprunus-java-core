package org.libprunus.ai.openai.reranking;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.libprunus.ai.catalog.AdapterIdentity;
import org.libprunus.ai.catalog.CacheMechanism;
import org.libprunus.ai.catalog.CacheProfile;
import org.libprunus.ai.catalog.CacheUse;
import org.libprunus.ai.catalog.RouteCacheRestrictions;
import org.libprunus.ai.catalog.ToolCount;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.identity.ProtocolId;
import org.libprunus.ai.protocol.ProtocolPlan;
import org.libprunus.ai.protocol.ProtocolRegistration;
import org.libprunus.ai.protocol.PublishedProtocolProvider;
import org.libprunus.ai.protocol.RouteSupport;
import org.libprunus.core.annotation.NotApi;

@NotApi
public final class RerankingProtocol implements PublishedProtocolProvider {

    private static final List<ProtocolId> PROTOCOLS = List.of(new ProtocolId("llama-cpp-rerank"));
    private static final String SERVER_BUILD = "b11556";
    private final AdapterIdentity artifact;
    private final int toolNameLimit;

    public RerankingProtocol(AdapterIdentity artifact, int toolNameLimit) {
        this.artifact = Objects.requireNonNull(artifact);
        this.toolNameLimit = toolNameLimit;
    }

    @Override
    public AdapterIdentity artifact() {
        return artifact;
    }

    @Override
    public List<ProtocolId> protocols() {
        return PROTOCOLS;
    }

    @Override
    public ProtocolPlan compile(ProtocolRegistration registration) {
        registration.requireProtocolField("Content-Type");
        var model = registration.model();
        var tools = model.toolsAndOutput();
        if (!PROTOCOLS.contains(model.protocol())
                || !model.operations().allowed().equals(Map.of(Operation.RERANK, Set.of(Delivery.SINGLE)))
                || model.routes().isEmpty()
                || !Set.of(ToolCount.NONE).containsAll(tools.tools())
                || !tools.answers().isEmpty()
                || !tools.strictness().isEmpty()
                || !tools.schema().isEmpty()
                || !tools.media().isEmpty()
                || !model.reasoning().efforts().isEmpty()
                || model.reasoning().summaries()
                || !model.reasoning().protectedBlocks().isEmpty()
                || model.processing().stream()
                        .anyMatch(profile -> !profile.resources().physical().isEmpty())) {
            throw new IllegalArgumentException("Unsupported reranking model profile");
        }
        var cache = CacheProfile.builder()
                .domain(registration.endpoint().cacheDomain())
                .mechanism(CacheMechanism.DISABLED_EXPLICIT)
                .allowedUses(Set.of(CacheUse.DISABLED))
                .boundaries(Set.of())
                .reuseControls(Set.of())
                .clearControls(Set.of())
                .build();
        var support = RouteSupport.builder()
                .cache(new RouteCacheRestrictions(cache.allowedUses(), Set.of(cache)))
                .encodableSearchModes(Set.of())
                .forcedSearchModes(Set.of())
                .build();
        var plan = ProtocolPlan.builder(registration, artifact)
                .batchOperations(Set.of())
                .toolNameLimit(toolNameLimit);
        model.routes().forEach((route, facts) -> {
            if (route.operation() != Operation.RERANK
                    || route.delivery() != Delivery.SINGLE
                    || facts.batch().isPresent()
                    || facts.embedding().isPresent()
                    || !facts.retention().mechanisms().isEmpty()) {
                throw new IllegalArgumentException("Unsupported reranking route");
            }
            var profile = registration
                    .verifiedDirectRoute(route, SERVER_BUILD)
                    .orElseThrow(() -> new IllegalArgumentException("Missing verified direct reranking profile"));
            var projection = new RerankingRequest(registration, route, profile);
            plan.routeSupport(route, support)
                    .projection(route, projection)
                    .decoder(route, exchange -> new RerankingDecoder(exchange, projection));
        });
        return plan.build();
    }
}
