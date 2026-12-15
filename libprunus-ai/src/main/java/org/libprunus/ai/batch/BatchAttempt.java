package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Optional;
import org.libprunus.ai.identity.BatchId;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.bytes.Bytes;

public final class BatchAttempt {

    private final OriginalBatchStage original;
    private final ExchangeId exchange;
    private final Bytes frozenDigest;
    private final BatchId batch;
    private final Optional<UploadedFile> originalUpload;

    BatchAttempt(
            OriginalBatchStage original,
            ExchangeId exchange,
            Bytes frozenDigest,
            BatchId batch,
            Optional<UploadedFile> originalUpload) {
        this.original = require(original, "original", DEFAULT);
        this.exchange = require(exchange, "exchange", DEFAULT);
        this.frozenDigest = require(frozenDigest, "frozen digest", DEFAULT);
        this.batch = require(batch, "batch", DEFAULT);
        this.originalUpload = require(originalUpload, "original upload", DEFAULT);
        DEFAULT.requireSha256(frozenDigest, "frozen digest");
        DEFAULT.requireCondition(
                (original.kind() == BatchStageKind.FILE_CREATION) == originalUpload.isPresent(),
                "original upload",
                RefusalRule.BINDING,
                "Original upload is required for file creation only");
        if (originalUpload.isPresent()) {
            UploadedFile file = originalUpload.get();
            original.requireCreationFrom(file);
            DEFAULT.requireCondition(
                    batch.equals(file.manifest().id()),
                    "batch id",
                    RefusalRule.BINDING,
                    "Batch id must match the original upload");
        }
    }

    boolean matches(OriginalBatchStage expected) {
        if (!original.equals(expected)) {
            return false;
        }
        return expected.lookupFacts()
                .map(facts -> frozenDigest.equals(facts.requestDigest())
                        && batch.equals(facts.manifest().id())
                        && switch (facts) {
                            case OriginalBatchStage.UploadFacts upload ->
                                original.lookupFacts()
                                        .map(stored -> stored.fileDigest().equals(upload.fileDigest()))
                                        .orElse(true);
                            case OriginalBatchStage.CreationFacts creation ->
                                originalUpload
                                        .filter(file -> creation.upload()
                                                        .stage()
                                                        .equals(file.upload().stage())
                                                && creation.upload().file().equals(file.id())
                                                && creation.fileDigest().equals(file.fileDigest()))
                                        .isPresent();
                        })
                .orElse(true);
    }

    public OriginalBatchStage original() {
        return original;
    }

    public ExchangeId exchange() {
        return exchange;
    }

    public Bytes frozenDigest() {
        return frozenDigest;
    }

    public BatchId batch() {
        return batch;
    }

    public Optional<UploadedFile> originalUpload() {
        return originalUpload;
    }
}
