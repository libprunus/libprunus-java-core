package org.libprunus.ai.client.fixture;

import java.util.List;
import org.libprunus.core.bytes.Bytes;

public sealed interface PeerBody
        permits PeerBody.KeepOpenBody, PeerBody.Gated, PeerBody.Unterminated, PeerBody.Truncated {
    /** The only bodies that may keep a connection open. */
    sealed interface KeepOpenBody extends PeerBody permits Sized, Streamed {}

    /** Content-Length framing, complete. */
    record Sized(Bytes content) implements KeepOpenBody {}

    /** Chunked, final chunk written. */
    record Streamed(List<Bytes> pieces) implements KeepOpenBody {
        public Streamed {
            pieces = List.copyOf(pieces);
        }
    }

    /** Head and {@code before}, then waits on the gate, then {@code after} and the stream's {@code ending}. */
    record Gated(PeerGate gate, List<Bytes> before, List<Bytes> after, Ending ending) implements PeerBody {
        public Gated {
            before = List.copyOf(before);
            after = List.copyOf(after);
        }
    }

    /** Chunked, no final chunk. */
    record Unterminated(List<Bytes> pieces, Ending ending) implements PeerBody {
        public Unterminated {
            if (ending == Ending.TERMINATED) {
                throw new IllegalArgumentException("An unterminated body has no final chunk to write");
            }
            pieces = List.copyOf(pieces);
        }
    }

    /** Content-Length announces one byte more than is written, then the connection closes. */
    record Truncated(Bytes content) implements PeerBody {}

    enum Ending {
        /** The final chunk is written. */
        TERMINATED,
        CLOSE_AT_ONCE,
        HOLD_UNTIL_CLIENT_CLOSES
    }
}
