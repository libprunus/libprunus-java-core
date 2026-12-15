package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class ProtocolId extends IdentityText {

    public ProtocolId(String text) {
        this(text, PROFILE);
    }

    public ProtocolId(String text, ConstructionBounds bounds) {
        super(text, bounds, "protocol id");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
