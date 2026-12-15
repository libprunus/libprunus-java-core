package org.libprunus.ai.catalog;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.IdentityText;

public final class ErasureMethodId extends IdentityText {

    public ErasureMethodId(String text) {
        this(text, PROFILE);
    }

    public ErasureMethodId(String text, ConstructionBounds bounds) {
        super(text, bounds, "erasure method");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
