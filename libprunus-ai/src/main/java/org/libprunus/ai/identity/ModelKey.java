package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class ModelKey extends IdentityText {

    public ModelKey(String text) {
        this(text, PROFILE);
    }

    public ModelKey(String text, ConstructionBounds bounds) {
        super(text, bounds, "model key");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
