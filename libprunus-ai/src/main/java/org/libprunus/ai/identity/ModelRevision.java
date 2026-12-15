package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class ModelRevision extends IdentityText {

    public ModelRevision(String text) {
        this(text, PROFILE);
    }

    public ModelRevision(String text, ConstructionBounds bounds) {
        super(text, bounds, "model revision");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
