package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Instant;
import java.util.Optional;
import org.libprunus.ai.identity.RemoteFileId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.bytes.Bytes;

public final class UploadedFile {

    private final RemoteFileId id;
    private final OriginalBatchStage upload;
    private final Bytes fileDigest;
    private final BatchObject cleanupTarget;
    private final UploadSubmissionProof submissionProof;
    private final BatchManifest manifest;

    UploadedFile(
            RemoteFileId id,
            OriginalBatchStage upload,
            Bytes fileDigest,
            BatchObject cleanupTarget,
            UploadSubmissionProof submissionProof,
            BatchManifest manifest,
            Optional<Instant> notAfter) {
        this.id = require(id, "id", DEFAULT);
        this.upload = require(upload, "upload", DEFAULT);
        this.fileDigest = require(fileDigest, "file digest", DEFAULT);
        this.cleanupTarget = require(cleanupTarget, "cleanup target", DEFAULT);
        this.submissionProof = require(submissionProof, "submission proof", DEFAULT);
        this.manifest = require(manifest, "original batch manifest", DEFAULT);
        manifest.requireCutoff(require(notAfter, "original member cutoff", DEFAULT));
        DEFAULT.requireSha256(fileDigest, "file digest");
        DEFAULT.requireCondition(
                upload.kind() == BatchStageKind.UPLOAD
                        && upload.equals(submissionProof.stage())
                        && upload.equals(cleanupTarget.original())
                        && cleanupTarget.kind() == BatchObjectKind.INPUT
                        && id.text().equals(cleanupTarget.id())
                        && upload.manifestDigest().equals(manifest.digest()),
                "uploaded file",
                RefusalRule.BINDING,
                "Uploaded file must match the original upload and cleanup target");
    }

    public RemoteFileId id() {
        return id;
    }

    public OriginalBatchStage upload() {
        return upload;
    }

    public Bytes fileDigest() {
        return fileDigest;
    }

    public BatchObject cleanupTarget() {
        return cleanupTarget;
    }

    UploadSubmissionProof submissionProof() {
        return submissionProof;
    }

    BatchManifest manifest() {
        return manifest;
    }

    Optional<Instant> notAfter() {
        return manifest.earliestMemberStart();
    }
}
