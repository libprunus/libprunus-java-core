package org.libprunus.ai.client;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.libprunus.ai.batch.BatchManifest;
import org.libprunus.ai.batch.BatchMember;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.request.ToolOffer;
import org.libprunus.ai.request.ToolReference;

public final class PreparedDecoding {
    private final OperationRoute route;
    private final EffectiveShape shape;
    private final Map<String, ToolReference> tools;
    private final List<HistoryReference> history;

    PreparedDecoding(
            OperationRoute route,
            EffectiveShape shape,
            Map<String, ToolReference> tools,
            List<HistoryReference> history) {
        this.route = route;
        this.shape = shape;
        this.tools = Map.copyOf(tools);
        this.history = List.copyOf(history);
    }

    static Optional<PreparedDecoding> batch(BatchManifest manifest, BatchMember member) {
        return require(manifest, "batch manifest", DEFAULT)
                .decoding(member)
                .map(original -> new PreparedDecoding(
                        original.route(),
                        new EffectiveShape.Generation(original.decoding().format(), new ToolOffer.AnswerOnly()),
                        Map.of(),
                        List.of()));
    }

    public OperationRoute route() {
        return route;
    }

    public EffectiveShape shape() {
        return shape;
    }

    public Map<String, ToolReference> tools() {
        return tools;
    }

    public List<HistoryReference> history() {
        return history;
    }
}
