package org.libprunus.ai.cache;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import org.libprunus.ai.cache.encoding.FramedBytes;
import org.libprunus.ai.catalog.ModelDescription;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.CacheDomain;
import org.libprunus.ai.request.MediaType;
import org.libprunus.ai.request.ToolOffer;
import org.libprunus.ai.routing.CachePartition;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;

/** A protocol may derive a key only within the domain and model chosen for this preparation. */
@NotApi
public final class ScopedRouteKey {
    private final CacheScope scope;
    private final ModelDescription description;
    private final ToolOffer offer;
    private final ConstructionBounds bounds;
    private final HmacSha256 keyedDigest;

    @NotApi
    public record Binding(CacheDomain domain, Optional<CachePartition> partition) {}

    public ScopedRouteKey(
            Binding binding,
            ModelDescription description,
            ToolOffer offer,
            ConstructionBounds bounds,
            UnaryOperator<Bytes> keyedDigest) {
        this.scope = CacheScope.of(binding.partition(), binding.domain());
        this.description = require(description, "model description", DEFAULT);
        this.offer = require(offer, "tool offer", DEFAULT);
        this.bounds = ConstructionBounds.requireBounds(bounds);
        this.keyedDigest = require(keyedDigest, "scoped digest operation", DEFAULT)::apply;
    }

    @NotApi
    public static final class Block {
        private final PrefixDigest.Block encoded;

        private Block(PrefixDigest.Block encoded) {
            this.encoded = encoded;
        }

        public static Block projected(Bytes category, Bytes bytes) {
            return new Block(new PrefixDigest.Block(category, bytes));
        }

        public static Block media(MediaType type, Bytes digest) {
            return new Block(PrefixDigest.Block.media(type, digest));
        }
    }

    public String optimizationKey(List<Block> throughBase) {
        return optimizationKey(FramedBytes.EMPTY, throughBase);
    }

    String optimizationKey(Bytes marker, List<Block> throughBase) {
        ConstructionBounds.requireItemCount(
                throughBase.size(), "cache blocks", bounds.items(), ConstructionBounds.ITEM_COUNT);
        var revision = description.registration().identity().revision();
        var input = PrefixDigest.PrefixInput.builder(bounds)
                .revision(revision)
                .semantics(description.semantics())
                .toolOffer(offer)
                .marker(marker)
                .ownedBlocks(throughBase.stream().map(block -> block.encoded).toList())
                .build();
        var base = PrefixDigest.base(input);
        var route = new PrefixDigest.RouteDigestInput(scope, PrefixDigest.FramingDomain.SINGLE, revision, base);
        return PrefixDigest.optimizationKey(PrefixDigest.route(route, keyedDigest));
    }
}
