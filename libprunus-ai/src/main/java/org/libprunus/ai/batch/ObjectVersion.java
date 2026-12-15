package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.IdentityText;

public final class ObjectVersion extends IdentityText {

    public ObjectVersion(String text) {
        this(text, PROFILE);
    }

    public ObjectVersion(String text, ConstructionBounds bounds) {
        super(text, bounds, "object version", Grammar.EXTERNAL);
    }

    public String text() {
        return value();
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }
}
