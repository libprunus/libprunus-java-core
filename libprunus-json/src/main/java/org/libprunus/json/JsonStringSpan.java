package org.libprunus.json;

import java.nio.ByteBuffer;
import java.util.OptionalLong;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;

@NotApi
public final class JsonStringSpan {

    private final Bytes source;
    private final long start;
    private final long end;

    JsonStringSpan(Bytes source, long start, long end) {
        this.source = source;
        this.start = start;
        this.end = end;
    }

    public long sourceStart() {
        return start;
    }

    public long sourceEnd() {
        return end;
    }

    public OptionalLong decodedCodePointAt(long sourceOffset) {
        if (sourceOffset < start + 1 || sourceOffset > end - 1) {
            throw new IllegalArgumentException("offset is outside the string contents");
        }

        ByteBuffer bytes = source.asReadOnlyBuffer();
        int index = Math.toIntExact(start + 1);
        int limit = Math.toIntExact(end - 1);
        ReadQuotedOrigins quoted = new ReadQuotedOrigins();
        quoted.acceptCodePoint(JsonLexical.QUOTE, start, index);
        long decodedCodePoints = 0;

        while (index < sourceOffset) {
            long decoded = Utf8CodePoints.decode(bytes, index, limit);
            if (decoded < 0) {
                throw new IllegalStateException("accepted string contains invalid UTF-8");
            }
            int nextIndex = index + Utf8CodePoints.byteLength(decoded);
            if (nextIndex > sourceOffset) {
                return OptionalLong.empty();
            }
            if (quoted.acceptCodePoint(Utf8CodePoints.codePoint(decoded), index, nextIndex)) {
                decodedCodePoints++;
            }
            index = nextIndex;
        }

        return quoted.decodedBoundary() ? OptionalLong.of(decodedCodePoints) : OptionalLong.empty();
    }
}
