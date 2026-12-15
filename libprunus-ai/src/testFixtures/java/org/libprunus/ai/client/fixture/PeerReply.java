package org.libprunus.ai.client.fixture;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.client.fixture.PeerBody.Gated;
import org.libprunus.ai.client.fixture.PeerBody.KeepOpenBody;
import org.libprunus.ai.client.fixture.PeerBody.Sized;
import org.libprunus.ai.client.fixture.PeerBody.Streamed;
import org.libprunus.ai.client.fixture.PeerBody.Truncated;
import org.libprunus.ai.client.fixture.PeerBody.Unterminated;
import org.libprunus.core.bytes.Bytes;

public sealed interface PeerReply permits PeerReply.Respond, PeerReply.KeepOpenRespond, PeerReply.Drop {
    /**
     * The connection closes after the reply. Header values are written in list order, one field line each; framing
     * fields and line breaks are refused.
     */
    record Respond(int status, Map<String, List<String>> headers, PeerBody body) implements PeerReply {
        public Respond {
            headers = PeerWire.validatedHeaders(headers);
        }
    }

    /** The connection stays open for the next request. */
    record KeepOpenRespond(int status, Map<String, List<String>> headers, KeepOpenBody body) implements PeerReply {
        public KeepOpenRespond {
            headers = PeerWire.validatedHeaders(headers);
        }
    }

    /** Closes without writing a byte. */
    record Drop() implements PeerReply {}

    /** 200, {@code application/json}. */
    static PeerReply json(String body) {
        return status(200, body);
    }

    /** Any status with a JSON body. */
    static PeerReply status(int status, String jsonBody) {
        return sized(status, contentType("application/json"), Bytes.copyOf(jsonBody.getBytes(UTF_8)));
    }

    static PeerReply sized(int status, Map<String, List<String>> headers, Bytes content) {
        return new Respond(status, headers, new Sized(content));
    }

    /** 200, {@code application/x-ndjson}. */
    static PeerReply ndjson(String body) {
        return sized(200, contentType("application/x-ndjson"), Bytes.copyOf(body.getBytes(UTF_8)));
    }

    /** 200, {@code text/event-stream}, one chunked piece. */
    static PeerReply events(String body) {
        return chunks("text/event-stream", List.of(Bytes.copyOf(body.getBytes(UTF_8))));
    }

    static PeerReply chunks(String mediaType, List<Bytes> pieces) {
        return new Respond(200, contentType(mediaType), new Streamed(pieces));
    }

    /** Chunked pieces, then the connection closes without the final chunk. */
    static PeerReply interrupted(String mediaType, List<Bytes> pieces) {
        return new Respond(200, contentType(mediaType), new Unterminated(pieces, PeerBody.Ending.CLOSE_AT_ONCE));
    }

    /** Chunked pieces, then the connection is held without the final chunk until the client closes it. */
    static PeerReply held(String mediaType, List<Bytes> pieces) {
        return new Respond(
                200, contentType(mediaType), new Unterminated(pieces, PeerBody.Ending.HOLD_UNTIL_CLIENT_CLOSES));
    }

    static PeerReply truncated(String mediaType, Bytes content) {
        return new Respond(200, contentType(mediaType), new Truncated(content));
    }

    static Gating gated(PeerGate gate) {
        return new Gating(gate);
    }

    static PeerReply keepingConnection(int status, Map<String, List<String>> headers, KeepOpenBody body) {
        return new KeepOpenRespond(status, headers, body);
    }

    static PeerReply drop() {
        return new Drop();
    }

    private static Map<String, List<String>> contentType(String mediaType) {
        return Map.of("Content-Type", List.of(mediaType));
    }

    final class Gating {
        private final PeerGate gate;
        private @Nullable String mediaType;
        private List<Bytes> before = List.of();
        private List<Bytes> after = List.of();
        private PeerBody.Ending ending = PeerBody.Ending.TERMINATED;

        private Gating(PeerGate gate) {
            this.gate = gate;
        }

        public Gating mediaType(String mediaType) {
            this.mediaType = mediaType;
            return this;
        }

        public Gating before(List<Bytes> pieces) {
            this.before = pieces;
            return this;
        }

        public Gating after(List<Bytes> pieces) {
            this.after = pieces;
            return this;
        }

        /** How the stream ends after {@code after}; the final chunk by default. */
        public Gating ending(PeerBody.Ending ending) {
            this.ending = ending;
            return this;
        }

        public PeerReply build() {
            String type = mediaType;
            if (type == null) {
                throw new IllegalStateException("A gated reply needs a media type");
            }
            return new Respond(200, contentType(type), new Gated(gate, before, after, ending));
        }
    }
}
