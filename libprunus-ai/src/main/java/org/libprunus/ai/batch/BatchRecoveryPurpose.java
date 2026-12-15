package org.libprunus.ai.batch;

public enum BatchRecoveryPurpose {
    LOOKUP(1),
    UPLOADED_FILE(2),
    ACCEPTED_BATCH(3),
    RETRIEVAL(4),
    CLEANUP(5);

    private final byte tag;

    BatchRecoveryPurpose(int tag) {
        this.tag = (byte) tag;
    }

    byte tag() {
        return tag;
    }

    private static final BatchRecoveryPurpose[] BY_TAG = byTag();

    private static BatchRecoveryPurpose[] byTag() {
        var purposes = values();
        var indexed = new BatchRecoveryPurpose[purposes.length + 1];
        for (var purpose : purposes) {
            indexed[purpose.tag] = purpose;
        }
        return indexed;
    }

    static BatchRecoveryPurpose fromTag(int tag) {
        if (tag <= 0 || tag >= BY_TAG.length) {
            throw BatchSnapshotCodec.malformed();
        }
        return BY_TAG[tag];
    }
}
