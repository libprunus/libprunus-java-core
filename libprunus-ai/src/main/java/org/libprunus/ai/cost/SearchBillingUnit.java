package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.IdentityText;

public final class SearchBillingUnit extends IdentityText {

    public SearchBillingUnit(String text) {
        this(text, PROFILE);
    }

    public SearchBillingUnit(String text, ConstructionBounds bounds) {
        super(text, bounds, "search billing unit");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
