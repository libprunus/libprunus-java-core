package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class CustomId extends IdentityText {

    public CustomId(String text) {
        this(text, PROFILE);
    }

    public CustomId(String text, ConstructionBounds bounds) {
        super(text, bounds, "custom id");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
