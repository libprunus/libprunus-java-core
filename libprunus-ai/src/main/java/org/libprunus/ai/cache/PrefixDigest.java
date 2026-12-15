package org.libprunus.ai.cache;

import static org.libprunus.ai.cache.encoding.FramedBytes.requireSha256;
import static org.libprunus.ai.cache.encoding.FramedBytes.utf8;
import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.cache.encoding.FramedBytes;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.ModelRevision;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.request.MediaType;
import org.libprunus.ai.request.ToolOffer;
import org.libprunus.core.bytes.Bytes;

final class PrefixDigest {

    private static final Bytes PREFIX_DOMAIN = utf8("model-prefix-v2");
    private static final Bytes SEPARATOR_KIND = utf8("separator");
    private static final Bytes MEDIA_KIND = utf8("context-media");
    private static final Bytes ANSWER_ONLY = utf8("answer_only");
    private static final Bytes TOOLS_OFFERED = utf8("tools_offered");
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();

    private PrefixDigest() {}

    static Bytes separator(CacheScope scope, FramingDomain domain, HmacSha256 hmac) {
        Bytes marker = authenticate(hmac, domain.separator, scope.partitionBytes(), scope.cacheDomainBytes());
        return utf8("pc-sep-v1:" + BASE64_URL.encodeToString(marker.toArray()) + "\n");
    }

    static Bytes base(PrefixInput input) {
        MessageDigest digest = FramedBytes.sha256();
        FramedBytes framing = new FramedBytes();
        framing.append(digest, PREFIX_DOMAIN);
        framing.append(digest, utf8(input.revision.text()));
        framing.append(digest, input.semantics);
        framing.append(digest, input.toolOfferBytes);
        framing.append(digest, SEPARATOR_KIND);
        framing.append(digest, input.marker);
        for (Block block : input.blocks) {
            framing.append(digest, block.kind());
            framing.append(digest, block.bytes());
        }
        return Bytes.copyOf(digest.digest());
    }

    static Bytes route(RouteDigestInput input, HmacSha256 hmac) {
        CacheScope scope = input.scope();
        return authenticate(
                hmac,
                input.domain().route,
                scope.partitionBytes(),
                scope.cacheDomainBytes(),
                utf8(input.revision().text()),
                input.baseDigest());
    }

    static String optimizationKey(Bytes routeDigest) {
        return "pc1_"
                + BASE64_URL.encodeToString(
                        requireSha256(routeDigest, "route digest").toArray());
    }

    private static Bytes authenticate(HmacSha256 hmac, Bytes... fields) {
        String subject = "cache hmac";
        HmacSha256 operation = require(hmac, subject, DEFAULT);
        Bytes input = FramedBytes.encode(fields);
        Bytes authenticated;
        try {
            authenticated = operation.authenticate(input);
        } catch (RuntimeException failure) {
            throw DEFAULT.invalid(RefusalRule.FAILED, subject, "Cache HMAC failed");
        }
        return requireSha256(authenticated, subject);
    }

    enum FramingDomain {
        SINGLE("model-separator-v1", "model-cache-v2"),
        NESTED("model-separator-nested-v1", "model-cache-nested-v2");

        private final Bytes separator;
        private final Bytes route;

        FramingDomain(String separator, String route) {
            this.separator = utf8(separator);
            this.route = utf8(route);
        }
    }

    record RouteDigestInput(CacheScope scope, FramingDomain domain, ModelRevision revision, Bytes baseDigest) {

        RouteDigestInput {
            require(scope, "cache scope", DEFAULT);
            require(domain, "framing domain", DEFAULT);
            require(revision, "model revision", DEFAULT);
            requireSha256(baseDigest, "base digest");
        }
    }

    record Block(Bytes kind, Bytes bytes) {

        Block {
            require(kind, "cache block kind", DEFAULT);
            require(bytes, "cache block bytes", DEFAULT, PLURAL);
        }

        static Block media(MediaType mime, Bytes contentHash) {
            return new Block(
                    MEDIA_KIND,
                    FramedBytes.encode(
                            utf8(require(mime, "media type", DEFAULT).mime().toLowerCase(Locale.ROOT)),
                            requireSha256(contentHash, "media digest")));
        }
    }

    static final class PrefixInput {

        private final ModelRevision revision;
        private final Bytes semantics;
        private final Bytes toolOfferBytes;
        private final Bytes marker;
        private final List<Block> blocks;

        private PrefixInput(Builder builder) {
            revision = require(builder.revision, "model revision", DEFAULT);
            semantics = require(builder.semantics, "description semantics", DEFAULT, PLURAL);
            toolOfferBytes = switch (require(builder.offer, "tool offer", DEFAULT)) {
                case ToolOffer.AnswerOnly ignored -> ANSWER_ONLY;
                case ToolOffer.Offered ignored -> TOOLS_OFFERED;
            };
            marker = builder.marker;
            String subject = "cache blocks";
            if (builder.ownedBlocks != null) {
                if (builder.blocks != null) {
                    throw DEFAULT.invalid(RefusalRule.CONFLICT, subject, "Cache blocks are supplied and owned at once");
                }
                requireItemCount(builder.ownedBlocks.size(), subject, builder.bounds.items(), ITEM_COUNT);
                blocks = builder.ownedBlocks;
            } else {
                List<Block> supplied = require(builder.blocks, subject, DEFAULT);
                requireItemCount(supplied.size(), subject, builder.bounds.items(), ITEM_COUNT);
                blocks = DEFAULT.copyOf(supplied, subject);
            }
        }

        static Builder builder() {
            return builder(PROFILE);
        }

        static Builder builder(ConstructionBounds bounds) {
            return new Builder(requireBounds(bounds));
        }

        static final class Builder {

            private final ConstructionBounds bounds;
            private final BuilderLifecycle lifecycle = new BuilderLifecycle();
            private @Nullable ModelRevision revision;
            private @Nullable Bytes semantics;
            private @Nullable ToolOffer offer;
            private Bytes marker = FramedBytes.EMPTY;
            private @Nullable List<Block> blocks;
            private @Nullable List<Block> ownedBlocks;

            private Builder(ConstructionBounds bounds) {
                this.bounds = bounds;
            }

            Builder revision(ModelRevision value) {
                revision = require(value, "model revision", DEFAULT);
                return this;
            }

            Builder semantics(Bytes value) {
                semantics = requireSha256(value, "description semantics");
                return this;
            }

            Builder toolOffer(ToolOffer value) {
                offer = require(value, "tool offer", DEFAULT);
                return this;
            }

            Builder marker(Bytes value) {
                marker = require(value, "cache marker", DEFAULT);
                return this;
            }

            Builder blocks(List<Block> value) {
                blocks = require(value, "cache blocks", DEFAULT, PLURAL);
                return this;
            }

            /** The list must be immutable and unshared: it is retained without a copy. */
            Builder ownedBlocks(List<Block> value) {
                ownedBlocks = require(value, "cache blocks", DEFAULT, PLURAL);
                return this;
            }

            PrefixInput build() {
                lifecycle.consume(DEFAULT, "prefix input");
                return new PrefixInput(this);
            }
        }
    }
}
