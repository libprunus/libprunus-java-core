package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class ExchangeId extends IdentityText {

    public ExchangeId(String text) {
        this(text, PROFILE);
    }

    public ExchangeId(String text, ConstructionBounds bounds) {
        super(text, bounds, "exchange id");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
