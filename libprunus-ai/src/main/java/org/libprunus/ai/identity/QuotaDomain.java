package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class QuotaDomain extends IdentityText {

    public QuotaDomain(String text) {
        this(text, PROFILE);
    }

    public QuotaDomain(String text, ConstructionBounds bounds) {
        super(text, bounds, "quota domain");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
