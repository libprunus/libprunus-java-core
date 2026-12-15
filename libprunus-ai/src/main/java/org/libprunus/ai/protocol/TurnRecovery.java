package org.libprunus.ai.protocol;

import java.util.List;
import java.util.Optional;
import org.libprunus.ai.request.FunctionTool;
import org.libprunus.ai.request.ToolResult;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;

@NotApi
public interface TurnRecovery {
    @NotApi
    interface Retained extends SingleCallDecoder.VerifiedTurn {
        Bytes prefix();
    }

    @NotApi
    record Result(ToolResult result, Optional<FunctionTool> accepted) {
        @Override
        public String toString() {
            return "Turn result";
        }
    }

    Optional<Bytes> complete(Bytes prefix, List<Result> ordered, int maximumBytes);
}
