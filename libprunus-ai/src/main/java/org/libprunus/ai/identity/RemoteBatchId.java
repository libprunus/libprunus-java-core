package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class RemoteBatchId extends IdentityText {

    public RemoteBatchId(String text) {
        this(text, PROFILE);
    }

    public RemoteBatchId(String text, ConstructionBounds bounds) {
        super(text, bounds, "remote batch id", Grammar.EXTERNAL);
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
