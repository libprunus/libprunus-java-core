package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class InstanceId extends IdentityText {

    public InstanceId(String text) {
        this(text, PROFILE);
    }

    public InstanceId(String text, ConstructionBounds bounds) {
        super(text, bounds, "instance id");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
