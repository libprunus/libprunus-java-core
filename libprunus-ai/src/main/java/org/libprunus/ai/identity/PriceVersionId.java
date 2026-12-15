package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class PriceVersionId extends IdentityText {

    public PriceVersionId(String text) {
        this(text, PROFILE);
    }

    public PriceVersionId(String text, ConstructionBounds bounds) {
        super(text, bounds, "price version id");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
