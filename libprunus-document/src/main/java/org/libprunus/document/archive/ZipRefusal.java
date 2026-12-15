package org.libprunus.document.archive;

import org.libprunus.document.DocumentRefusal;
import org.libprunus.document.DocumentRefusal.ArchiveStage;

public enum ZipRefusal {
    INVALID_NAME,
    DUPLICATE_NAME,
    NAME_COMPARISON_UNPROVABLE,
    NAME_WORK_LIMIT,
    MEMBER_LIMIT,
    INPUT_LIMIT,
    OUTPUT_LIMIT,
    INVALID_PASSWORD,
    MEMBER_BATCH_MISMATCH,
    INVALID_MEMBER_SIZE,
    STREAM_LENGTH_MISMATCH;

    void log(ArchiveStage stage) {
        DocumentRefusal.logArchive(name(), stage);
    }
}
