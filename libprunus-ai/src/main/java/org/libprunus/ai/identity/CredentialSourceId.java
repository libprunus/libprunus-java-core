package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class CredentialSourceId extends IdentityText {

    public CredentialSourceId(String text) {
        this(text, PROFILE);
    }

    public CredentialSourceId(String text, ConstructionBounds bounds) {
        super(text, bounds, "credential source id");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.REDACTED;
    }

    public String text() {
        return value();
    }
}
