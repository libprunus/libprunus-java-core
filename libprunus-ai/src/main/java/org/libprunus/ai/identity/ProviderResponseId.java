package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class ProviderResponseId extends IdentityText {

    public ProviderResponseId(String text) {
        this(text, PROFILE);
    }

    public ProviderResponseId(String text, ConstructionBounds bounds) {
        super(text, bounds, "provider response id", Grammar.EXTERNAL);
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
