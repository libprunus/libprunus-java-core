package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class RemoteFileId extends IdentityText {

    public RemoteFileId(String text) {
        this(text, PROFILE);
    }

    public RemoteFileId(String text, ConstructionBounds bounds) {
        super(text, bounds, "remote file id", Grammar.EXTERNAL);
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
