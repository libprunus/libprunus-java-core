package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.MAXIMUM_TEXT_UTF16_UNITS;
import static org.libprunus.ai.construction.Validation.DEFAULT;
import static org.libprunus.ai.construction.diagnostic.TextValidation.TEXT;
import static org.libprunus.ai.construction.diagnostic.TextValidation.requireText;

import org.libprunus.ai.identity.ProtocolId;

public record ProtocolBlockPosition(ProtocolId protocol, String path) {

    public ProtocolBlockPosition {
        require(protocol, "protocol identity", DEFAULT);
        requireText(
                require(path, "protocol block path", DEFAULT), MAXIMUM_TEXT_UTF16_UNITS, "protocol block path", TEXT);
    }
}
