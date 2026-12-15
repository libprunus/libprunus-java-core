package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.IdentityText;

public final class SearchConversionVersion extends IdentityText {

    public SearchConversionVersion(String text) {
        this(text, PROFILE);
    }

    public SearchConversionVersion(String text, ConstructionBounds bounds) {
        super(text, bounds, "search conversion version");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
