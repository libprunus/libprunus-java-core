package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class BatchStageId extends IdentityText {

    public BatchStageId(String text) {
        this(text, PROFILE);
    }

    public BatchStageId(String text, ConstructionBounds bounds) {
        super(text, bounds, "batch stage id");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
