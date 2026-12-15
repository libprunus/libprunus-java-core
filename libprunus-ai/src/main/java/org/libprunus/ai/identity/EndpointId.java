package org.libprunus.ai.identity;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;

public final class EndpointId extends IdentityText {

    public EndpointId(String text) {
        this(text, PROFILE);
    }

    public EndpointId(String text, ConstructionBounds bounds) {
        super(text, bounds, "endpoint id");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
