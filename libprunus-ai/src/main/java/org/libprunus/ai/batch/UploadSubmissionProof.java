package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.bytes.Bytes;

final class UploadSubmissionProof {

    private final OriginalBatchStage stage;
    private final ExchangeId exchange;
    private final Bytes evidence;

    UploadSubmissionProof(OriginalBatchStage stage, ExchangeId exchange, Bytes evidence) {
        this.stage = require(stage, "stage", DEFAULT);
        this.exchange = require(exchange, "exchange", DEFAULT);
        this.evidence = require(evidence, "evidence", DEFAULT);
        DEFAULT.requireCondition(
                stage.kind() == BatchStageKind.UPLOAD,
                "upload submission proof",
                RefusalRule.BINDING,
                "Upload submission proof must bind an upload stage");
        DEFAULT.requireNonempty(evidence.size() > 0, "upload submission evidence");
    }

    OriginalBatchStage stage() {
        return stage;
    }

    ExchangeId exchange() {
        return exchange;
    }

    Bytes evidence() {
        return evidence;
    }
}
