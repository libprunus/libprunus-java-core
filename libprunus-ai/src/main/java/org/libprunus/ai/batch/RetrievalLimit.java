package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.Validation.DEFAULT;

public record RetrievalLimit(long bytes, int records) {

    public RetrievalLimit {
        DEFAULT.requirePositive(bytes, "retrieval bytes");
        DEFAULT.requirePositive(records, "retrieval records");
    }
}
