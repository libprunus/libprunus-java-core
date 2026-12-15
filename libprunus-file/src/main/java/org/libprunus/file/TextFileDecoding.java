package org.libprunus.file;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackInputStream;
import java.io.Reader;
import java.io.SequenceInputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.annotation.NotApi;

@NotApi
public final class TextFileDecoding {
    private static final int BUFFER_SIZE = 8192;

    private TextFileDecoding() {}

    public static Result decode(
            InputStream source, long maximumInputBytes, int maximumCharacters, BooleanSupplier cancelled)
            throws IOException {
        Objects.requireNonNull(source);
        Objects.requireNonNull(cancelled);
        if (maximumInputBytes < 0 || maximumCharacters < 0) {
            throw new IllegalArgumentException("Text decoding limits must be nonnegative");
        }

        var segments = new ArrayList<ByteArrayInputStream>();
        long remaining = maximumInputBytes;
        while (remaining > 0) {
            if (cancelled.getAsBoolean()) return Problem.CANCELLED;
            byte[] buffer = new byte[(int) Math.min(remaining, BUFFER_SIZE)];
            int count = source.readNBytes(buffer, 0, buffer.length);
            if (count > 0) segments.add(new ByteArrayInputStream(buffer, 0, count));
            if (count < buffer.length) return decodeSegments(segments, maximumCharacters, cancelled);
            remaining -= count;
        }
        if (cancelled.getAsBoolean()) return Problem.CANCELLED;
        int excess = source.read();
        if (cancelled.getAsBoolean()) return Problem.CANCELLED;
        return excess == -1 ? decodeSegments(segments, maximumCharacters, cancelled) : Problem.INPUT_LIMIT;
    }

    private static Result decodeSegments(
            List<ByteArrayInputStream> segments, int maximumCharacters, BooleanSupplier cancelled) throws IOException {
        if (cancelled.getAsBoolean()) return Problem.CANCELLED;
        try (var input = new SequenceInputStream(Collections.enumeration(segments));
                Reader reader = reader(input, Encoding.UTF8_OR_UTF16)) {
            char[] buffer = new char[BUFFER_SIZE];
            @Nullable StringBuilder text = new StringBuilder();
            while (!cancelled.getAsBoolean()) {
                int count = reader.read(buffer);
                if (cancelled.getAsBoolean()) return Problem.CANCELLED;
                if (count < 0) return text == null ? Problem.CHARACTER_LIMIT : new Decoded(text.toString());
                if (text != null) {
                    if (count > maximumCharacters - text.length()) text = null;
                    else text.append(buffer, 0, count);
                }
            }
            return Problem.CANCELLED;
        } catch (CharacterCodingException malformed) {
            return cancelled.getAsBoolean() ? Problem.CANCELLED : Problem.INVALID_ENCODING;
        }
    }

    static Reader reader(InputStream input, Encoding encoding) throws IOException {
        var stream = new PushbackInputStream(input, 3);
        byte[] prefix = new byte[3];
        int count = stream.readNBytes(prefix, 0, prefix.length);
        Charset charset = StandardCharsets.UTF_8;
        int consumed = 0;
        if (count == 3 && (prefix[0] & 255) == 239 && (prefix[1] & 255) == 187 && (prefix[2] & 255) == 191) {
            consumed = 3;
        } else if (encoding == Encoding.UTF8_OR_UTF16 && count >= 2) {
            if ((prefix[0] & 255) == 255 && (prefix[1] & 255) == 254) {
                charset = StandardCharsets.UTF_16LE;
                consumed = 2;
            } else if ((prefix[0] & 255) == 254 && (prefix[1] & 255) == 255) {
                charset = StandardCharsets.UTF_16BE;
                consumed = 2;
            }
        }
        stream.unread(prefix, consumed, count - consumed);
        return new InputStreamReader(stream, charset.newDecoder());
    }

    enum Encoding {
        UTF8,
        UTF8_OR_UTF16
    }

    @NotApi
    public sealed interface Result permits Decoded, Problem {}

    @NotApi
    public record Decoded(String text) implements Result {
        public Decoded {
            Objects.requireNonNull(text);
        }
    }

    @NotApi
    public enum Problem implements Result {
        INPUT_LIMIT,
        INVALID_ENCODING,
        CHARACTER_LIMIT,
        CANCELLED
    }
}
