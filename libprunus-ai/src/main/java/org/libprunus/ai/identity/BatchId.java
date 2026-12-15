package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class BatchId extends IdentityText {

    public BatchId(String text) {
        this(text, PROFILE);
    }

    public BatchId(String text, ConstructionBounds bounds) {
        super(text, bounds, "batch id");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
