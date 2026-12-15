package org.libprunus.ai.identity.fixture

import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.IdentityText

final class ExternalIdentity extends IdentityText {

    ExternalIdentity(String text) {
        this(text, ConstructionBounds.PROFILE)
    }

    ExternalIdentity(String text, ConstructionBounds bounds) {
        super(text, bounds, 'external identity')
    }

    @Override
    protected Disclosure disclosure() {
        Disclosure.REDACTED
    }

    String text() {
        value()
    }
    static final class Printed extends IdentityText {
        Printed(String text) {
            this(text, ConstructionBounds.PROFILE)
        }

        Printed(String text, ConstructionBounds bounds) {
            super(text, bounds, 'printed external identity')
        }

        @Override
        protected Disclosure disclosure() {
            Disclosure.PRINTED
        }
    }
}
