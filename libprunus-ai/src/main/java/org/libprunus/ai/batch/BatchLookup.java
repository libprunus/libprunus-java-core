package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.outcome.RedirectResponse;

public sealed interface BatchLookup
        permits BatchLookup.Found, BatchLookup.NotHandedOff, BatchLookup.Uncertain, BatchLookup.Redirected {

    record Found(BatchAcceptedObject object) implements BatchLookup {
        public Found {
            require(object, "object", DEFAULT);
        }
    }

    record NotHandedOff() implements BatchLookup {}

    record Uncertain() implements BatchLookup {}

    record Redirected(RedirectResponse response) implements BatchLookup {
        public Redirected {
            require(response, "response", DEFAULT);
        }
    }
}
