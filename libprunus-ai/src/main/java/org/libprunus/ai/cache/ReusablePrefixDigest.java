package org.libprunus.ai.cache;

import static org.libprunus.ai.cache.encoding.FramedBytes.requireSha256;
import static org.libprunus.ai.cache.encoding.FramedBytes.sizeOf;
import static org.libprunus.ai.cache.encoding.FramedBytes.utf8;
import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.security.MessageDigest;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.cache.PrefixHistory.ProjectedBlock;
import org.libprunus.ai.cache.encoding.FramedBytes;
import org.libprunus.ai.catalog.CacheBoundary;
import org.libprunus.ai.catalog.CacheProfile;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.BackendId;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.ModelIdentity;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.identity.ProcessingId;
import org.libprunus.ai.identity.ProtocolId;
import org.libprunus.ai.routing.SlotCandidate;
import org.libprunus.core.bytes.Bytes;

final class ReusablePrefixDigest {

    private static final Bytes DOMAIN = utf8("model-reusable-prefix-v1");
    private static final Bytes BACKEND = utf8("backend");
    private static final Bytes SLOT = utf8("slot");
    private static final Bytes UNBOUND = FramedBytes.encode(utf8("unbound"));
    private final Bytes partition;
    private final Bytes cacheDomain;

    ReusablePrefixDigest(CacheScope scope) {
        require(scope, "cache scope", DEFAULT);
        partition = scope.requireReusePartition();
        cacheDomain = scope.cacheDomainBytes();
    }

    Bytes through(
            Compatibility compatibility, CacheBoundary boundary, VerifiedBinding binding, List<ProjectedBlock> prefix) {
        MessageDigest digest = FramedBytes.sha256();
        FramedBytes framing = new FramedBytes();
        framing.append(digest, DOMAIN);
        framing.append(digest, partition);
        framing.append(digest, cacheDomain);
        framing.append(digest, compatibility.bytes);
        framing.append(digest, require(boundary, "cache boundary", DEFAULT).spellingBytes());
        framing.append(digest, bindingBytes(binding));
        for (ProjectedBlock block : prefix) {
            appendBlock(digest, framing, block);
        }
        return Bytes.copyOf(digest.digest());
    }

    private static void appendBlock(MessageDigest digest, FramedBytes framing, ProjectedBlock block) {
        long idsSize = 0;
        for (Bytes id : block.associationIds()) {
            idsSize += sizeOf(id);
        }
        framing.appendNested(
                digest, sizeOf(block.category()) + sizeOf(block.role()) + Long.BYTES + idsSize + sizeOf(block.bytes()));
        framing.append(digest, block.category());
        framing.append(digest, block.role());
        framing.appendNested(digest, idsSize);
        for (Bytes id : block.associationIds()) {
            framing.append(digest, id);
        }
        framing.append(digest, block.bytes());
    }

    private static Bytes bindingBytes(VerifiedBinding binding) {
        return switch (require(binding, "verified cache binding", DEFAULT)) {
            case VerifiedBinding.Unbound ignored -> UNBOUND;
            case VerifiedBinding.Backend backend ->
                FramedBytes.encode(BACKEND, utf8(backend.backend().text()));
            case VerifiedBinding.Slot slot -> {
                SlotCandidate candidate = slot.candidate();
                yield FramedBytes.encode(
                        SLOT,
                        utf8(candidate.physical().backend().text()),
                        FramedBytes.unsignedInt(candidate.physical().number()),
                        FramedBytes.unsignedLong(candidate.generation().value()));
            }
        };
    }

    static final class Compatibility {

        private final Bytes bytes;

        private Compatibility(Builder builder) {
            ModelIdentity identity = require(builder.model, "model identity", DEFAULT);
            CacheProfile cache = require(builder.cache, "cache profile", DEFAULT);
            bytes = FramedBytes.encode(
                    utf8(identity.key().text()),
                    utf8(identity.revision().text()),
                    require(builder.semantics, "description semantics", DEFAULT, PLURAL),
                    utf8(require(builder.protocol, "protocol identity", DEFAULT).text()),
                    utf8(require(builder.processing, "processing identity", DEFAULT)
                            .text()),
                    utf8(cache.mechanism().spelling()),
                    utf8(require(builder.operation, "operation", DEFAULT).spelling()),
                    utf8(require(builder.delivery, "delivery", DEFAULT).spelling()));
        }

        static Builder builder() {
            return new Builder();
        }

        static final class Builder {

            private final BuilderLifecycle lifecycle = new BuilderLifecycle();
            private @Nullable ModelIdentity model;
            private @Nullable Bytes semantics;
            private @Nullable ProtocolId protocol;
            private @Nullable ProcessingId processing;
            private @Nullable CacheProfile cache;
            private @Nullable Operation operation;
            private @Nullable Delivery delivery;

            private Builder() {}

            Builder model(ModelIdentity value) {
                model = require(value, "model identity", DEFAULT);
                return this;
            }

            Builder semantics(Bytes value) {
                semantics = requireSha256(value, "description semantics");
                return this;
            }

            Builder protocol(ProtocolId value) {
                protocol = require(value, "protocol identity", DEFAULT);
                return this;
            }

            Builder processing(ProcessingId value) {
                processing = require(value, "processing identity", DEFAULT);
                return this;
            }

            Builder cache(CacheProfile value) {
                cache = require(value, "cache profile", DEFAULT);
                return this;
            }

            Builder operation(Operation value) {
                operation = require(value, "operation", DEFAULT);
                return this;
            }

            Builder delivery(Delivery value) {
                delivery = require(value, "delivery", DEFAULT);
                return this;
            }

            Compatibility build() {
                lifecycle.consume(DEFAULT, "cache compatibility");
                return new Compatibility(this);
            }
        }
    }

    sealed interface VerifiedBinding {

        record Unbound() implements VerifiedBinding {}

        record Backend(BackendId backend) implements VerifiedBinding {

            public Backend {
                require(backend, "cache backend", DEFAULT);
            }
        }

        record Slot(SlotCandidate candidate) implements VerifiedBinding {

            public Slot {
                require(candidate, "cache slot", DEFAULT);
            }
        }
    }
}
