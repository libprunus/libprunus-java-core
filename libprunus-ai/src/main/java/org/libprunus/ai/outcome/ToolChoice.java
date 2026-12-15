package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.OUTCOME;

import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.identity.ProviderCallId;
import org.libprunus.ai.request.ToolReference;
import org.libprunus.json.JsonValue;

public record ToolChoice(ToolReference tool, ProviderCallId call, JsonValue arguments) {
    public ToolChoice {
        BuilderLifecycle.require(tool, "tool reference", OUTCOME);
        BuilderLifecycle.require(call, "provider call id", OUTCOME);
        BuilderLifecycle.require(arguments, "tool arguments", OUTCOME, PLURAL);
    }

    @Override
    public String toString() {
        return "ToolChoice";
    }
}
