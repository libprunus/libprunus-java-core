package org.libprunus.ai.protocol;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.ITEM_COUNT;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireItemCount;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.libprunus.ai.cache.ScopedRouteKey;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.identity.ExchangeId;
import org.libprunus.ai.request.AnswerFormat;
import org.libprunus.ai.request.CallRequest;
import org.libprunus.ai.request.FunctionTool;
import org.libprunus.ai.request.ToolOffer;
import org.libprunus.ai.request.ToolReference;
import org.libprunus.ai.wire.FrozenRequest;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;

/** The ordinary wire encoder installed on a compiled route. */
@NotApi
public interface SingleCallProjection extends CompiledBlockProjection {

    Encoding encode(Input input, Budget budget);

    default Encoding reopen(Input input, Budget budget, FrozenRequest request) {
        return new Encoding.Unsupported();
    }

    @NotApi
    record Input(
            ProtocolPlan plan,
            CallRequest request,
            Optional<ProtocolPlan.ProjectedRequest> generation,
            List<NamedTool> tools,
            List<Bytes> history) {}

    @NotApi
    record NamedTool(String wireName, FunctionTool definition) {}

    @NotApi
    interface OriginalEvidenceReader {
        /** Authenticate the evidence version, signature, pinned plan, route and original exchange before returning facts. */
        OriginalShape read(ProtocolPlan plan, OperationRoute route, ExchangeId exchange, Bytes encoding);
    }

    @NotApi
    sealed interface OriginalShape {
        @NotApi
        record Generation(AnswerFormat format, ToolOffer offer, Map<String, ToolReference> tools, List<Bytes> history)
                implements OriginalShape {
            public Generation {
                require(format, "original answer format", DEFAULT);
                require(offer, "original tool offer", DEFAULT);
                requireItemCount(
                        require(tools, "original tool bindings", DEFAULT).size(),
                        "original tool bindings",
                        PROFILE.items(),
                        ITEM_COUNT);
                requireItemCount(
                        require(history, "original history", DEFAULT).size(),
                        "original history",
                        PROFILE.items(),
                        ITEM_COUNT);
                tools = Map.copyOf(tools);
                history = DEFAULT.copyOf(history, "original history");
            }

            @Override
            public String toString() {
                return "Generation";
            }
        }

        @NotApi
        record Embedding(int inputCount, int dimension) implements OriginalShape {}

        @NotApi
        record Reranking(int inputCount, int limit) implements OriginalShape {}

        @NotApi
        enum Failure implements OriginalShape {
            UNAVAILABLE,
            INVALID
        }
    }

    @NotApi
    record Budget(int maximumBytes, Optional<ScopedRouteKey> routeKey) {}

    @NotApi
    sealed interface Encoding {
        @NotApi
        non-sealed interface Encoded extends Encoding {
            FrozenRequest request();
        }

        @NotApi
        record TooLarge() implements Encoding {}

        @NotApi
        record Unsupported() implements Encoding {}
    }
}
