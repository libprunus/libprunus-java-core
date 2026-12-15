package org.libprunus.ai.openai.responses;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.core.bytes.BytesBuilder;
import org.libprunus.json.JsonObject;

/** Locates spans only after the entire immutable record has passed the JSON reader. */
final class ResponsesSequence {
    private static final ByteBuffer INPUT =
            StandardCharsets.UTF_8.encode("\"input\"").asReadOnlyBuffer();
    private static final ByteBuffer COMMA = ByteBuffer.wrap(new byte[] {','}).asReadOnlyBuffer();

    private ResponsesSequence() {}

    static Optional<Bytes> output(Bytes record, JsonObject root, JsonObject terminal) {
        try {
            return Optional.of(extract(record, root, terminal));
        } catch (RuntimeException unavailable) {
            return Optional.empty();
        }
    }

    private static Bytes extract(Bytes record, JsonObject root, JsonObject terminal) {
        var bytes = record.asReadOnlyBuffer();
        if (terminal != root) {
            member(bytes, root, "response");
        }
        member(bytes, terminal, "output");
        int start = bytes.position();
        if (bytes.get(start) != '[') {
            throw invalid();
        }
        skip(bytes);
        int size = bytes.position() - start;
        var result = BytesBuilder.withCapacityHint(size, size);
        result.append(bytes.slice(start, size));
        return result.seal();
    }

    private static void member(ByteBuffer bytes, JsonObject object, String field) {
        expect(bytes, '{');
        for (var member : object.members()) {
            skip(bytes);
            expect(bytes, ':');
            whitespace(bytes);
            if (member.name().equals(field)) {
                return;
            }
            skip(bytes);
            expect(bytes, ',');
        }
        throw invalid();
    }

    static boolean containsTurn(Bytes request, Bytes turn) {
        var bytes = request.asReadOnlyBuffer();
        input(bytes);
        int start = bytes.position();
        while (bytes.get(bytes.position()) != ']') {
            skip(bytes);
            if (bytes.get(bytes.position()) == ']') {
                int length = turn.size() - 2;
                int offset = bytes.position() - length;
                return offset >= start
                        && (offset == start || bytes.get(offset - 1) == ',')
                        && bytes.slice(offset, length)
                                .equals(turn.asReadOnlyBuffer().slice(1, length));
            }
            expect(bytes, ',');
            whitespace(bytes);
        }
        return false;
    }

    static Bytes join(Bytes first, Bytes second, int maximum) {
        var output = BytesBuilder.withCapacityHint(Math.min(first.size(), maximum), maximum);
        output.append(first.asReadOnlyBuffer().limit(first.size() - 1));
        output.append(COMMA.duplicate());
        output.append(second.asReadOnlyBuffer().position(1));
        return output.seal();
    }

    record Replay(List<Bytes> sequences, int first, int count) {
        Bytes preserve(Bytes body, int maximum) {
            if (sequences.isEmpty()) {
                return body;
            }
            var bytes = body.asReadOnlyBuffer();
            input(bytes);
            for (int index = 0; index < first; index++) {
                skip(bytes);
                expect(bytes, ',');
            }
            int start = bytes.position();
            for (int index = 0; index < count; index++) {
                if (index > 0) {
                    expect(bytes, ',');
                }
                skip(bytes);
            }
            var output = BytesBuilder.withCapacityHint(body.size(), maximum);
            output.append(body.asReadOnlyBuffer().limit(start));
            for (int index = 0; index < sequences.size(); index++) {
                if (index > 0) {
                    output.append(COMMA.duplicate());
                }
                var sequence = sequences.get(index);
                output.append(sequence.asReadOnlyBuffer().position(1).limit(sequence.size() - 1));
            }
            output.append(bytes);
            return output.seal();
        }

        @Override
        public String toString() {
            return "Responses replay";
        }
    }

    private static void input(ByteBuffer bytes) {
        expect(bytes, '{');
        while (bytes.hasRemaining()) {
            int start = bytes.position();
            skip(bytes);
            boolean found = bytes.slice(start, bytes.position() - start).equals(INPUT);
            expect(bytes, ':');
            if (found) {
                expect(bytes, '[');
                return;
            }
            skip(bytes);
            expect(bytes, ',');
        }
        throw invalid();
    }

    private static void skip(ByteBuffer bytes) {
        whitespace(bytes);
        int nesting = 0;
        while (bytes.hasRemaining()) {
            switch (bytes.get(bytes.position())) {
                case '"':
                    bytes.get();
                    while (true) {
                        int next = bytes.get();
                        if (next == '"') {
                            break;
                        }
                        if (next == '\\') {
                            bytes.get();
                        }
                    }
                    if (nesting == 0) {
                        return;
                    }
                    break;
                case '[', '{':
                    bytes.get();
                    nesting++;
                    break;
                case ']', '}':
                    if (nesting == 0) {
                        return;
                    }
                    bytes.get();
                    if (--nesting == 0) {
                        return;
                    }
                    break;
                case ',':
                    if (nesting == 0) {
                        return;
                    }
                    bytes.get();
                    break;
                default:
                    bytes.get();
            }
        }
        throw invalid();
    }

    private static void expect(ByteBuffer bytes, char expected) {
        whitespace(bytes);
        if (bytes.get() != expected) {
            throw invalid();
        }
    }

    private static void whitespace(ByteBuffer bytes) {
        while (bytes.hasRemaining() && bytes.get(bytes.position()) >= 0 && bytes.get(bytes.position()) <= ' ') {
            bytes.get();
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid Responses span");
    }
}
