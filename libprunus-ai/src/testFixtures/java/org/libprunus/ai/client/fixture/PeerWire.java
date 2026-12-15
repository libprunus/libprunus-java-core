package org.libprunus.ai.client.fixture;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.US_ASCII;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.client.fixture.PeerBody.Gated;
import org.libprunus.ai.client.fixture.PeerBody.Sized;
import org.libprunus.ai.client.fixture.PeerBody.Streamed;
import org.libprunus.ai.client.fixture.PeerBody.Truncated;
import org.libprunus.ai.client.fixture.PeerBody.Unterminated;
import org.libprunus.ai.client.fixture.PeerReply.KeepOpenRespond;
import org.libprunus.ai.client.fixture.PeerReply.Respond;
import org.libprunus.core.bytes.Bytes;

/** HTTP/1.1 framing for {@link ModelPeer}: request head and body parsing, reply writing. */
final class PeerWire {
    private static final int MAXIMUM_BODY_BYTES = 1 << 20;
    private static final int MAXIMUM_HEAD_BYTES = 16 * 1024;
    private static final byte[] LINE_END = "\r\n".getBytes(US_ASCII);
    private static final int MAXIMUM_HEAD_LINES = MAXIMUM_HEAD_BYTES / LINE_END.length;

    private enum Persistence {
        CLOSE("close"),
        KEEP_ALIVE("keep-alive");

        private final String headerValue;

        Persistence(String headerValue) {
            this.headerValue = headerValue;
        }
    }

    private enum FramingName {
        CONTENT_LENGTH("Content-Length"),
        TRANSFER_ENCODING("Transfer-Encoding"),
        CONNECTION("Connection");

        private final String fieldName;

        FramingName(String fieldName) {
            this.fieldName = fieldName;
        }
    }

    private enum TransferCoding {
        CHUNKED("chunked");

        private static final Map<String, TransferCoding> BY_WIRE_NAME = Arrays.stream(values())
                .collect(Collectors.toUnmodifiableMap(coding -> coding.wireName, Function.identity()));

        private final String wireName;

        TransferCoding(String wireName) {
            this.wireName = wireName;
        }

        static @Nullable TransferCoding ofWire(String wireName) {
            return BY_WIRE_NAME.get(wireName);
        }
    }

    private enum Verb {
        CONNECT("CONNECT"),
        /** Any method token the peer has no behaviour for; it has no spelling of its own. */
        OTHER(null);

        private static final Map<String, Verb> BY_WIRE_NAME = Arrays.stream(values())
                .filter(verb -> verb.wireName != null)
                .collect(Collectors.toUnmodifiableMap(verb -> verb.wireName, Function.identity()));

        private final @Nullable String wireName;

        Verb(@Nullable String wireName) {
            this.wireName = wireName;
        }

        static Verb ofWire(String wireName) {
            return BY_WIRE_NAME.getOrDefault(wireName, OTHER);
        }
    }

    private record StartLine(String method, Verb verb, String target) {}

    /** What one reply writes: the head fields, the body and whether the connection stays open. */
    record Delivery(int status, Map<String, List<String>> headers, PeerBody body, Persistence persistence) {
        static Delivery closing(Respond respond) {
            return new Delivery(respond.status(), respond.headers(), respond.body(), Persistence.CLOSE);
        }

        static Delivery keepingOpen(KeepOpenRespond keepOpen) {
            return new Delivery(keepOpen.status(), keepOpen.headers(), keepOpen.body(), Persistence.KEEP_ALIVE);
        }
    }

    private static final Set<String> FRAMING_NAMES = Collections.unmodifiableSet(Arrays.stream(FramingName.values())
            .map(name -> name.fieldName)
            .collect(Collectors.toCollection(() -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER))));

    private PeerWire() {}

    /** An ordered, immutable copy of reply headers; framing fields and line breaks are refused. */
    static Map<String, List<String>> validatedHeaders(Map<String, List<String>> headers) {
        Map<String, List<String>> copy = new LinkedHashMap<>();
        headers.forEach((name, values) -> {
            if (name.isEmpty() || name.indexOf(':') >= 0 || hasLineBreak(name)) {
                throw new IllegalArgumentException("Not a header field name: " + name);
            }
            if (FRAMING_NAMES.contains(name)) {
                throw new IllegalArgumentException("The peer writes the framing field itself: " + name);
            }
            for (String value : values) {
                if (hasLineBreak(value)) {
                    throw new IllegalArgumentException("A header value of " + name + " has a line break");
                }
            }
            copy.put(name, List.copyOf(values));
        });
        return Collections.unmodifiableMap(copy);
    }

    private static boolean hasLineBreak(String text) {
        return text.indexOf('\r') >= 0 || text.indexOf('\n') >= 0;
    }

    /** The head text without its terminating blank line; null when the stream ends before its first byte. */
    static @Nullable String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int matched = 0;
        while (matched < 4) {
            int next = in.read();
            if (next < 0 && head.size() == 0) {
                return null;
            }
            if (next < 0 || head.size() > MAXIMUM_HEAD_BYTES) {
                throw new IOException("Request head is incomplete or too long");
            }
            head.write(next);
            matched = next == (matched % 2 == 0 ? '\r' : '\n') ? matched + 1 : next == '\r' ? 1 : 0;
        }
        String text = head.toString(ISO_8859_1);
        return text.substring(0, text.length() - 4);
    }

    /** Whether the head is a CONNECT request for exactly this authority. */
    static boolean isConnectTo(String head, String authority) throws IOException {
        StartLine line = startLine(head);
        return switch (line.verb()) {
            case CONNECT -> line.target().equals(authority);
            case OTHER -> false;
        };
    }

    /** The next request on the stream, or null when the client closed it before sending one. */
    static @Nullable PeerRequest readRequest(InputStream in, OutputStream out, int connection) throws IOException {
        String head = readHead(in);
        if (head == null) {
            return null;
        }
        StartLine start = startLine(head);
        int lineEnd = head.indexOf("\r\n");
        Map<String, List<String>> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (lineEnd >= 0) {
            String[] lines = head.substring(lineEnd + 2).split("\r\n");
            if (lines.length > MAXIMUM_HEAD_LINES) {
                throw new IOException("Request head has too many lines");
            }
            for (String line : lines) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.computeIfAbsent(line.substring(0, colon).trim(), name -> new ArrayList<>())
                            .add(line.substring(colon + 1).trim());
                }
            }
        }
        if (headers.getOrDefault("Expect", List.of()).stream().anyMatch("100-continue"::equalsIgnoreCase)) {
            out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(US_ASCII));
            out.flush();
        }
        return PeerRequest.builder()
                .connection(connection)
                .method(start.method())
                .target(start.target())
                .headers(headers)
                .body(Bytes.copyOf(readBody(in, headers)))
                .build();
    }

    private static StartLine startLine(String head) throws IOException {
        int lineEnd = head.indexOf("\r\n");
        String[] parts = (lineEnd < 0 ? head : head.substring(0, lineEnd)).split(" ", 3);
        if (parts.length < 2) {
            throw new IOException("Malformed request line");
        }
        return new StartLine(parts[0], Verb.ofWire(parts[0]), parts[1]);
    }

    static void deliver(
            OutputStream out, InputStream in, Delivery delivery, Function<PeerGate, PeerGate.Parking> gateParker)
            throws IOException {
        switch (delivery.body()) {
            case Sized sized -> {
                writeHead(
                        out,
                        delivery,
                        framingLine(FramingName.CONTENT_LENGTH, sized.content().size()));
                out.write(sized.content().toArray());
                out.flush();
            }
            case Streamed streamed -> {
                writeHead(out, delivery, chunkedLine());
                writeChunks(out, streamed.pieces());
                end(out, in, PeerBody.Ending.TERMINATED);
            }
            case Gated gated -> {
                writeHead(out, delivery, chunkedLine());
                writeChunks(out, gated.before());
                out.flush();
                switch (gateParker.apply(gated.gate())) {
                    case OPENED -> {}
                    case TIMED_OUT, INTERRUPTED -> throw new IOException("The gate did not open");
                }
                writeChunks(out, gated.after());
                end(out, in, gated.ending());
            }
            case Unterminated unterminated -> {
                writeHead(out, delivery, chunkedLine());
                writeChunks(out, unterminated.pieces());
                end(out, in, unterminated.ending());
            }
            case Truncated truncated -> {
                writeHead(
                        out,
                        delivery,
                        framingLine(
                                FramingName.CONTENT_LENGTH, truncated.content().size() + 1));
                out.write(truncated.content().toArray());
                out.flush();
            }
        }
    }

    private static String framingLine(FramingName name, Object value) {
        return name.fieldName + ": " + value;
    }

    private static String chunkedLine() {
        return framingLine(FramingName.TRANSFER_ENCODING, TransferCoding.CHUNKED.wireName);
    }

    private static void end(OutputStream out, InputStream in, PeerBody.Ending ending) throws IOException {
        switch (ending) {
            case TERMINATED -> writeFinalChunk(out);
            case CLOSE_AT_ONCE -> {}
            case HOLD_UNTIL_CLIENT_CLOSES -> awaitClientClose(in);
        }
    }

    private static void writeHead(OutputStream out, Delivery delivery, String framing) throws IOException {
        StringBuilder head =
                new StringBuilder("HTTP/1.1 ").append(delivery.status()).append(" Reply\r\n");
        delivery.headers()
                .forEach((name, values) -> values.forEach(
                        value -> head.append(name).append(": ").append(value).append("\r\n")));
        head.append(framingLine(FramingName.CONNECTION, delivery.persistence().headerValue))
                .append("\r\n");
        head.append(framing).append("\r\n\r\n");
        out.write(head.toString().getBytes(ISO_8859_1));
        out.flush();
    }

    private static void writeChunks(OutputStream out, List<Bytes> pieces) throws IOException {
        for (Bytes piece : pieces) {
            if (piece.size() == 0) {
                continue;
            }
            out.write(Integer.toHexString(piece.size()).getBytes(US_ASCII));
            out.write(LINE_END);
            out.write(piece.toArray());
            out.write(LINE_END);
            out.flush();
        }
    }

    private static void writeFinalChunk(OutputStream out) throws IOException {
        out.write("0\r\n\r\n".getBytes(US_ASCII));
        out.flush();
    }

    private static void awaitClientClose(InputStream in) {
        try {
            while (in.read() >= 0) {
                // The client sends nothing more; the read ends when it closes the connection or the read bound lapses.
            }
        } catch (IOException closed) {
            // A closed or timed out connection is the expected end of a held reply.
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        for (int next = in.read(); next != '\n'; next = in.read()) {
            if (next < 0 || line.size() > MAXIMUM_HEAD_BYTES) {
                throw new IOException("Chunk header is incomplete or too long");
            }
            line.write(next);
        }
        return line.toString(ISO_8859_1).strip();
    }

    private static byte[] readBody(InputStream in, Map<String, List<String>> headers) throws IOException {
        try {
            List<String> codings = headers.getOrDefault(FramingName.TRANSFER_ENCODING.fieldName, List.of()).stream()
                    .flatMap(value -> Arrays.stream(value.split(",")))
                    .map(coding -> coding.strip().toLowerCase(Locale.ROOT))
                    .filter(coding -> !coding.isEmpty())
                    .toList();
            if (!codings.isEmpty()) {
                if (TransferCoding.ofWire(codings.getLast()) != TransferCoding.CHUNKED) {
                    throw new IOException("Request transfer coding does not end in chunked");
                }
                return readChunkedBody(in);
            }
            List<String> lengths = headers.getOrDefault(FramingName.CONTENT_LENGTH.fieldName, List.of());
            int length = lengths.isEmpty() ? 0 : Integer.parseInt(lengths.getFirst());
            if (length < 0 || length > MAXIMUM_BODY_BYTES) {
                throw new IOException("Request body is too long");
            }
            return readExactly(in, length);
        } catch (NumberFormatException malformed) {
            throw new IOException("Malformed request framing", malformed);
        }
    }

    private static byte[] readExactly(InputStream in, int length) throws IOException {
        byte[] content = in.readNBytes(length);
        if (content.length < length) {
            throw new IOException("The client closed the connection inside the request body");
        }
        return content;
    }

    private static byte[] readChunkedBody(InputStream in) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (int size = chunkSize(readLine(in)); size != 0; size = chunkSize(readLine(in))) {
            if (size > MAXIMUM_BODY_BYTES - body.size()) {
                throw new IOException("Request body is too long");
            }
            body.write(readExactly(in, size));
            if (!readLine(in).isEmpty()) {
                throw new IOException("A chunk is not followed by a line break");
            }
        }
        int trailerLines = 0;
        int trailerBytes = 0;
        for (String line = readLine(in); !line.isEmpty(); line = readLine(in)) {
            trailerLines++;
            trailerBytes += line.length() + LINE_END.length;
            if (trailerLines > MAXIMUM_HEAD_LINES || trailerBytes > MAXIMUM_HEAD_BYTES) {
                throw new IOException("Request trailer is too long");
            }
        }
        return body.toByteArray();
    }

    private static int chunkSize(String line) throws IOException {
        int extension = line.indexOf(';');
        int size = Integer.parseInt(extension < 0 ? line : line.substring(0, extension), 16);
        if (size < 0) {
            throw new IOException("Malformed chunk size");
        }
        return size;
    }
}
