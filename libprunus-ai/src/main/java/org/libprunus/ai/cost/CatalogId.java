package org.libprunus.ai.cost;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.IdentityText;

public final class CatalogId extends IdentityText {

    public CatalogId(String text) {
        this(text, PROFILE);
    }

    public CatalogId(String text, ConstructionBounds bounds) {
        super(text, bounds, "catalog id");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
