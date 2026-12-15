package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.identity.RemoteBatchId;
import org.libprunus.ai.logging.RefusalRule;

public final class AcceptedBatch {

    private final RemoteBatchId id;
    private final OriginalBatchStage creation;
    private final BatchManifest manifest;
    private final AcceptanceTiming timing;

    AcceptedBatch(RemoteBatchId id, OriginalBatchStage creation, BatchManifest manifest, AcceptanceTiming timing) {
        this.id = require(id, "id", DEFAULT);
        this.creation = require(creation, "creation", DEFAULT);
        this.manifest = require(manifest, "manifest", DEFAULT);
        this.timing = require(timing, "timing", DEFAULT);
        DEFAULT.requireCondition(
                creation.kind() == BatchStageKind.FILE_CREATION
                        && creation.manifestDigest().equals(manifest.digest()),
                "accepted batch",
                RefusalRule.BINDING,
                "Accepted batch must match the original creation stage and manifest");
    }

    public RemoteBatchId id() {
        return id;
    }

    public OriginalBatchStage creation() {
        return creation;
    }

    public BatchManifest manifest() {
        return manifest;
    }

    public AcceptanceTiming timing() {
        return timing;
    }
}
