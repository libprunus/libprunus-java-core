package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Instant;
import java.util.Optional;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.core.bytes.Bytes;

final class BatchStageFields {

    private final OriginalBatchStage original;
    private final FrozenRequest request;

    BatchStageFields(OriginalBatchStage original, OriginalBatchStage.LookupFacts facts, FrozenRequest request) {
        this.original = require(original, "original", DEFAULT).forLookup(facts);
        this.request = require(request, "request", DEFAULT);
    }

    static BatchStageFields of(FrozenBatchStage stage) {
        return switch (stage) {
            case FrozenBatchStage.Upload upload -> upload.fields();
            case FrozenBatchStage.FileCreation creation -> creation.fields();
        };
    }

    OriginalBatchStage original() {
        return original;
    }

    BatchManifest manifest() {
        return original.lookupFacts().orElseThrow().manifest();
    }

    FrozenRequest request() {
        return request;
    }

    Optional<Instant> notAfter() {
        return manifest().earliestMemberStart();
    }

    Bytes requestDigest() {
        return original.lookupFacts().orElseThrow().requestDigest();
    }
}
