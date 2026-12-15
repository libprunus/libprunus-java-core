package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class MeteringRuleId extends IdentityText {

    public MeteringRuleId(String text) {
        this(text, PROFILE);
    }

    public MeteringRuleId(String text, ConstructionBounds bounds) {
        super(text, bounds, "metering rule id");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
