package org.libprunus.ai.openai.responses;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.libprunus.ai.cache.CacheBlockBytes;
import org.libprunus.ai.cache.CacheBlockBytes.ToolBlock;
import org.libprunus.ai.cache.ScopedRouteKey;
import org.libprunus.ai.catalog.CacheBoundary;
import org.libprunus.ai.catalog.CacheReuseControl;
import org.libprunus.ai.catalog.CacheUse;
import org.libprunus.ai.catalog.RouteConstraints;
import org.libprunus.ai.protocol.ProtocolPlan.ProjectedBlock;
import org.libprunus.ai.protocol.SingleCallProjection;
import org.libprunus.core.bytes.Bytes;

/** The optimization key of one request, derived from the request's own ordered blocks up to the base boundary. */
final class ResponsesCacheKey {
    private static final Bytes TOOL = Bytes.copyOf("tool".getBytes(UTF_8));
    private static final Bytes SCHEMA = Bytes.copyOf("schema".getBytes(UTF_8));

    private final ScopedRouteKey route;
    private final List<ProjectedBlock> blocks;
    private final List<ScopedRouteKey.Block> tools = new ArrayList<>();
    private final List<ScopedRouteKey.Block> schema = new ArrayList<>(1);

    private ResponsesCacheKey(ScopedRouteKey route, List<ProjectedBlock> blocks) {
        this.route = route;
        this.blocks = blocks;
    }

    /** Present only when the call has a route key and one registered route profile supports it. */
    static Optional<ResponsesCacheKey> select(
            SingleCallProjection.Budget budget, RouteConstraints constraints, List<ProjectedBlock> blocks) {
        return budget.routeKey()
                .filter(ignored -> constraints.cache().profiles().stream()
                        .anyMatch(profile -> profile.reuseControls().contains(CacheReuseControl.OPTIMIZATION_KEY)
                                && profile.allowedUses().contains(CacheUse.REUSE)
                                && profile.boundaries().contains(CacheBoundary.BASE)))
                .map(route -> new ResponsesCacheKey(route, blocks));
    }

    void tool(ToolBlock block, int bound) {
        tools.add(ScopedRouteKey.Block.projected(TOOL, CacheBlockBytes.tool(block, bound)));
    }

    void schema(Bytes canonical) {
        schema.add(ScopedRouteKey.Block.projected(SCHEMA, canonical));
    }

    String optimizationKey() {
        var throughBase = new ArrayList<>(tools);
        for (var block : blocks) {
            switch (block) {
                case ProjectedBlock.Text text -> {
                    if (text.kind() == ProjectedBlock.Kind.TURN) {
                        return route.optimizationKey(throughBase);
                    }
                    throughBase.add(ScopedRouteKey.Block.projected(
                            Bytes.copyOf(text.kind().spelling().getBytes(UTF_8)), text.bytes()));
                    if (text.kind() == ProjectedBlock.Kind.INSTRUCTION) {
                        throughBase.addAll(schema);
                    }
                }
                case ProjectedBlock.Media media ->
                    throughBase.add(ScopedRouteKey.Block.media(
                            media.value().type(), media.value().contentHash()));
            }
        }
        return route.optimizationKey(throughBase);
    }
}
