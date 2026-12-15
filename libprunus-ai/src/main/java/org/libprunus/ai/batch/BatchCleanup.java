package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.outcome.RedirectResponse;

public sealed interface BatchCleanup {

    enum State implements BatchCleanup {
        VERIFIED,
        PENDING,
        UNAVAILABLE
    }

    record Redirected(RedirectResponse response) implements BatchCleanup {
        public Redirected {
            require(response, "redirect response", DEFAULT);
        }
    }
}
