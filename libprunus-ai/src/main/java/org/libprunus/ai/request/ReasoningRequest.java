package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Optional;
import org.libprunus.ai.reasoning.ReasoningEffort;

public record ReasoningRequest(Optional<ReasoningEffort> effort, SummarySelection summary) {

    public ReasoningRequest {
        require(effort, "reasoning effort option", DEFAULT);
        require(summary, "reasoning summary selection", DEFAULT);
    }
}
