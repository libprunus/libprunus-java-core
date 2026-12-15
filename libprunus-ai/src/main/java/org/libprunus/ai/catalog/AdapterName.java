package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.IdentityText;

public final class AdapterName extends IdentityText {

    public AdapterName(String text) {
        this(text, PROFILE);
    }

    public AdapterName(String text, ConstructionBounds bounds) {
        super(text, bounds, "adapter name");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
