package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class ProviderItemId extends IdentityText {

    public ProviderItemId(String text) {
        this(text, PROFILE);
    }

    public ProviderItemId(String text, ConstructionBounds bounds) {
        super(text, bounds, "provider item id", Grammar.EXTERNAL);
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
