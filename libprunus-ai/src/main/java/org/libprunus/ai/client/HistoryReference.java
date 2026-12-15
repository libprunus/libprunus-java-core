package org.libprunus.ai.client;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.core.bytes.Bytes;

public record HistoryReference(Bytes digest) {
    public HistoryReference {
        DEFAULT.requireSha256(require(digest, "history digest", DEFAULT), "history digest");
    }

    @Override
    public String toString() {
        return "HistoryReference";
    }
}
