package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

public sealed interface ObjectLocator permits ObjectLocator.Versioned, ObjectLocator.Immutable {

    record Versioned(ObjectVersion version) implements ObjectLocator {
        public Versioned {
            require(version, "version", DEFAULT);
        }
    }

    record Immutable() implements ObjectLocator {}
}
