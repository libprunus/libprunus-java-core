package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.IdentityText;

public final class RegionId extends IdentityText {

    public RegionId(String text) {
        this(text, PROFILE);
    }

    public RegionId(String text, ConstructionBounds bounds) {
        super(text, bounds, "region", Grammar.ORIGINAL_REGION);
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
