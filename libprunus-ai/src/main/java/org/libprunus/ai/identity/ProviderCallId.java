package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class ProviderCallId extends IdentityText {

    public ProviderCallId(String text) {
        this(text, PROFILE);
    }

    public ProviderCallId(String text, ConstructionBounds bounds) {
        super(text, bounds, "provider call id", Grammar.EXTERNAL);
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
