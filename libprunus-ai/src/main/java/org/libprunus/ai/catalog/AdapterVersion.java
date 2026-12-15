package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.IdentityText;

public final class AdapterVersion extends IdentityText {

    public AdapterVersion(String text) {
        this(text, PROFILE);
    }

    public AdapterVersion(String text, ConstructionBounds bounds) {
        super(text, bounds, "adapter version");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
