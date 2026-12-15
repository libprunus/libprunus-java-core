package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.Validation.DEFAULT;

public record RetrievalUsage(long bytes, int records) {

    public RetrievalUsage {
        DEFAULT.requireNonnegative(bytes, "used retrieval bytes");
        DEFAULT.requireNonnegative(records, "used retrieval records");
    }
}
