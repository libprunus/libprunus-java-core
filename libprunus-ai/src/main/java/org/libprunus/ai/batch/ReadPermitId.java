package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.IdentityText;

public final class ReadPermitId extends IdentityText {

    public ReadPermitId(String text) {
        this(text, PROFILE);
    }

    public ReadPermitId(String text, ConstructionBounds bounds) {
        super(text, bounds, "read permit id");
    }

    public String text() {
        return value();
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.REDACTED;
    }
}
