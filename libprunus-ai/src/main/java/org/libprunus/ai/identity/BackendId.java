package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class BackendId extends IdentityText {

    public BackendId(String text) {
        this(text, PROFILE);
    }

    public BackendId(String text, ConstructionBounds bounds) {
        super(text, bounds, "backend id");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
