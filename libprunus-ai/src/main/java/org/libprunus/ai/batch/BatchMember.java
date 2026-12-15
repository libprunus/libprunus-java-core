package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.identity.CustomId;

public record BatchMember(CustomId id, int ordinal) {

    public BatchMember {
        require(id, "id", DEFAULT);
        DEFAULT.requireNonnegative(ordinal, "ordinal");
    }
}
