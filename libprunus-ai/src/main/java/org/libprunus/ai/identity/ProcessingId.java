package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class ProcessingId extends IdentityText {

    public ProcessingId(String text) {
        this(text, PROFILE);
    }

    public ProcessingId(String text, ConstructionBounds bounds) {
        super(text, bounds, "processing id");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
