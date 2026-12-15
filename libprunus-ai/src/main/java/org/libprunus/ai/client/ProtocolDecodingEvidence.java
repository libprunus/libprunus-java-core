package org.libprunus.ai.client;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.core.bytes.Bytes;

public record ProtocolDecodingEvidence(Bytes encoding) {
    public ProtocolDecodingEvidence {
        require(encoding, "protocol evidence", DEFAULT);
    }

    @Override
    public String toString() {
        return "ProtocolDecodingEvidence";
    }
}
