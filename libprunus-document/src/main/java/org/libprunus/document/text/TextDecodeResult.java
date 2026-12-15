package org.libprunus.document.text;

import java.util.Objects;

public sealed interface TextDecodeResult {
    record Decoded(String text) implements TextDecodeResult {
        public Decoded {
            Objects.requireNonNull(text);
        }
    }

    record Refused(Reason reason) implements TextDecodeResult {
        public Refused {
            Objects.requireNonNull(reason);
        }
    }

    record Cancelled() implements TextDecodeResult {}

    enum Reason {
        INVALID_ENCODING,
        INPUT_LIMIT,
        CHARACTER_LIMIT
    }
}
