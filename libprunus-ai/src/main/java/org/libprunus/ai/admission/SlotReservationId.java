package org.libprunus.ai.admission;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;

import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.identity.IdentityText;

public final class SlotReservationId extends IdentityText {

    public SlotReservationId(String text) {
        this(text, PROFILE);
    }

    SlotReservationId(String text, ConstructionBounds bounds) {
        super(text, bounds, "slot reservation id");
    }

    @Override
    protected Disclosure disclosure() {
        return Disclosure.PRINTED;
    }

    public String text() {
        return value();
    }
}
