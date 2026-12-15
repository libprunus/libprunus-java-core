package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class AccountId extends IdentityText {

    public AccountId(String text) {
        this(text, PROFILE);
    }

    public AccountId(String text, ConstructionBounds bounds) {
        super(text, bounds, "account id");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
