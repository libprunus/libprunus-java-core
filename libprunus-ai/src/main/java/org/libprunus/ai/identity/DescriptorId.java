package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class DescriptorId extends IdentityText {

    public DescriptorId(String text) {
        this(text, PROFILE);
    }

    public DescriptorId(String text, ConstructionBounds bounds) {
        super(text, bounds, "descriptor id");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
