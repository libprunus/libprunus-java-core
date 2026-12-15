package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.logging.RefusalRule;

public sealed interface FrozenBatchStage permits FrozenBatchStage.Upload, FrozenBatchStage.FileCreation {

    default OriginalBatchStage original() {
        return BatchStageFields.of(this).original();
    }

    default BatchManifest manifest() {
        return BatchStageFields.of(this).manifest();
    }

    final class Upload implements FrozenBatchStage {

        private final BatchStageFields fields;

        Upload(BatchStageFields fields) {
            this.fields = require(fields, "batch stage fields", DEFAULT);
            DEFAULT.requireCondition(
                    fields.original().kind() == BatchStageKind.UPLOAD,
                    "upload stage",
                    RefusalRule.BINDING,
                    "Upload stage must carry original upload fields");
        }

        BatchStageFields fields() {
            return fields;
        }
    }

    final class FileCreation implements FrozenBatchStage {

        private final BatchStageFields fields;
        private final UploadedFile file;

        FileCreation(BatchStageFields fields, UploadedFile file) {
            this.fields = require(fields, "batch stage fields", DEFAULT);
            this.file = require(file, "uploaded file", DEFAULT);
            fields.original().requireCreationFrom(file);
            DEFAULT.requireCondition(
                    fields.manifest().id().equals(file.manifest().id())
                            && fields.notAfter().equals(file.notAfter()),
                    "file creation stage",
                    RefusalRule.BINDING,
                    "File creation stage must match the original upload");
        }

        BatchStageFields fields() {
            return fields;
        }

        UploadedFile file() {
            return file;
        }
    }
}
