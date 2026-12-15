package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class ReceiverId extends IdentityText {

    public ReceiverId(String text) {
        this(text, PROFILE);
    }

    public ReceiverId(String text, ConstructionBounds bounds) {
        super(text, bounds, "receiver id");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
