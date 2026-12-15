package org.libprunus.ai.request;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Optional;
import java.util.function.UnaryOperator;
import org.libprunus.ai.identity.ProviderCallId;
import org.libprunus.json.JsonValue;

/** Only the producer decides which kind a result is; the shape of an output value never makes it an error. */
public sealed interface ToolResult {

    ProviderCallId call();

    @FunctionalInterface
    interface Projection {
        JsonValue apply(UnaryOperator<JsonValue> envelope);
    }

    record Output(ProviderCallId call, JsonValue value, Optional<Projection> projection) implements ToolResult {
        public Output(ProviderCallId call, JsonValue value) {
            this(call, value, Optional.empty());
        }

        public JsonValue projected(UnaryOperator<JsonValue> envelope) {
            return projection.isPresent() ? projection.get().apply(envelope) : value;
        }

        public Output {
            require(call, "provider call identity", DEFAULT);
            require(value, "tool result", DEFAULT);
            require(projection, "tool projection", DEFAULT);
        }

        @Override
        public String toString() {
            return "ToolResult.Output";
        }
    }

    record ClosedError(ProviderCallId call, ToolError error) implements ToolResult {
        public ClosedError {
            require(call, "provider call identity", DEFAULT);
            require(error, "tool error", DEFAULT);
        }

        @Override
        public String toString() {
            return "ToolResult.ClosedError";
        }
    }
}
