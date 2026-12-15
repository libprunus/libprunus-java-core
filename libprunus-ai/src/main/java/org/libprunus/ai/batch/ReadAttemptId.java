package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.IdentityText;

public final class ReadAttemptId extends IdentityText {

    public ReadAttemptId(String text) {
        this(text, PROFILE);
    }

    public ReadAttemptId(String text, ConstructionBounds bounds) {
        super(text, bounds, "read attempt id");
    }

    public String text() {
        return value();
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.REDACTED;
    }
}
