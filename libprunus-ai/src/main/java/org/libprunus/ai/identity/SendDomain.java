package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class SendDomain extends IdentityText {

    public SendDomain(String text) {
        this(text, PROFILE);
    }

    public SendDomain(String text, ConstructionBounds bounds) {
        super(text, bounds, "send domain");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
