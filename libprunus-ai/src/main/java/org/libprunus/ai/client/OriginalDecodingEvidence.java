package org.libprunus.ai.client;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.identity.ExchangeId;

public record OriginalDecodingEvidence(ExchangeId exchange, ProtocolDecodingEvidence protocol) {
    public OriginalDecodingEvidence {
        require(exchange, "original exchange", DEFAULT);
        require(protocol, "protocol evidence", DEFAULT);
    }

    @Override
    public String toString() {
        return "OriginalDecodingEvidence";
    }
}
