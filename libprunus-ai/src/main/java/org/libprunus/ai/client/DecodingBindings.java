package org.libprunus.ai.client;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.List;
import java.util.Map;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.request.ToolReference;

public record DecodingBindings(Map<String, ToolReference> tools, List<HistoryReference> history) {
    public DecodingBindings {
        int maximum = ConstructionBounds.PROFILE.items();
        ConstructionBounds.requireItemCount(
                require(tools, "tool bindings", DEFAULT).size(),
                "tool bindings",
                maximum,
                ConstructionBounds.ITEM_COUNT);
        ConstructionBounds.requireItemCount(
                require(history, "history references", DEFAULT).size(),
                "history references",
                maximum,
                ConstructionBounds.ITEM_COUNT);
        tools = Map.copyOf(tools);
        history = DEFAULT.copyOf(history, "history references");
    }

    @Override
    public String toString() {
        return "DecodingBindings";
    }
}
