package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class CacheDomain extends IdentityText {

    public CacheDomain(String text) {
        this(text, PROFILE);
    }

    public CacheDomain(String text, ConstructionBounds bounds) {
        super(text, bounds, "cache domain");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
