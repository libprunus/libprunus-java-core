package org.libprunus.ai.batch;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.identity.CustomId;
import org.libprunus.ai.request.CallRequest;

public record BatchInput(CustomId id, CallRequest request) {

    public BatchInput {
        require(id, "id", DEFAULT);
        require(request, "request", DEFAULT);
    }
}
