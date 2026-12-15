package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.logging.RefusalRule;

public final class FileCreationPreparation {

    private final OriginalBatchStage original;
    private final UploadedFile file;
    private final FileCreationStage assertion;

    FileCreationPreparation(OriginalBatchStage original, UploadedFile file, FileCreationStage assertion) {
        this.original = require(original, "original", DEFAULT);
        this.file = require(file, "file", DEFAULT);
        this.assertion = require(assertion, "assertion", DEFAULT);
        original.requireCreationFrom(file);
        DEFAULT.requireCondition(
                original.stage().equals(assertion.id()),
                "file creation stage",
                RefusalRule.BINDING,
                "File creation stage must match the requested stage identity");
    }

    OriginalBatchStage original() {
        return original;
    }

    UploadedFile file() {
        return file;
    }

    FileCreationStage assertion() {
        return assertion;
    }
}
