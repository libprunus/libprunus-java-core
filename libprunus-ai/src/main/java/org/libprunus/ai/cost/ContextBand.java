package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.IdentityText;

public final class ContextBand extends IdentityText {

    public ContextBand(String text) {
        this(text, PROFILE);
    }

    public ContextBand(String text, ConstructionBounds bounds) {
        super(text, bounds, "context band");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
