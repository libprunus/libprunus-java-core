package org.libprunus.ai.protocol;

import java.util.Objects;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonWriteResult;

@NotApi
public sealed interface BlockEncoding {

    @NotApi
    record Written(Bytes bytes) implements BlockEncoding {
        public Written {
            Objects.requireNonNull(bytes);
        }
    }

    @NotApi
    enum Problem implements BlockEncoding {
        BINDING_MISMATCH,
        INVALID,
        TOO_LARGE
    }

    static BlockEncoding from(JsonWriteResult result) {
        return switch (result) {
            case JsonWriteResult.Written written -> new Written(written.utf8());
            case JsonWriteResult.Rejected rejected ->
                switch (rejected.kind()) {
                    case NUMBER_OUT_OF_RANGE -> Problem.INVALID;
                    case BYTE_LIMIT, TEXT_LENGTH -> Problem.TOO_LARGE;
                };
            case JsonWriteResult.Digested ignored -> throw new IllegalArgumentException("Expected a byte writer");
        };
    }
}
