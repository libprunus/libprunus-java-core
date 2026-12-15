package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.bytes.Bytes;

public final class ReadCheckpoint {

    static final Bytes EMPTY_PREFIX = Bytes.copyOf(BatchFileBody.newDigest().digest());

    private final BatchObject object;
    private final long recordsRead;
    private final Bytes verifiedPrefix;

    ReadCheckpoint(BatchObject object, long recordsRead, Bytes verifiedPrefix) {
        this.object = require(object, "object", DEFAULT);
        DEFAULT.requireCondition(
                !object.cleanupOnly(),
                "read checkpoint",
                RefusalRule.BINDING,
                "A cleanup object cannot authorize reading");
        this.recordsRead = recordsRead;
        this.verifiedPrefix = require(verifiedPrefix, "verified prefix", DEFAULT);
        DEFAULT.requireNonnegative(recordsRead, "records read");
        DEFAULT.requireSha256(verifiedPrefix, "verified prefix");
    }

    BatchObject object() {
        return object;
    }

    long recordsRead() {
        return recordsRead;
    }

    Bytes verifiedPrefix() {
        return verifiedPrefix;
    }

    public static ReadCheckpoint beginning(BatchObject object) {
        return new ReadCheckpoint(object, 0, EMPTY_PREFIX);
    }
}
