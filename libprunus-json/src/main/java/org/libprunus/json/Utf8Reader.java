package org.libprunus.json;

import java.io.IOException;
import java.io.Reader;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

final class Utf8Reader extends Reader {

    private static final int CHUNK_BYTES = 4096;
    private static final int END = -1;

    private sealed interface Stage permits Open, Inactive {}

    private record Open(Utf8ChunkSource source) implements Stage {}

    private enum Inactive implements Stage {
        PREFIX_COMPLETE,
        END_DELIVERED,
        CLOSED
    }

    private final byte[] input = new byte[CHUNK_BYTES];
    private final byte[] scratch = new byte[Utf8CodePoints.MAXIMUM_BYTES];
    private final ReadOrigins origins;
    private final WrittenBudget budget;
    private Stage stage;
    private @Nullable ReadFault boundary;
    private long inputStart;
    private int inputIndex;
    private int inputLength;
    private char pendingLowSurrogate;

    Utf8Reader(Utf8ChunkSource source, JsonLimits limits, ReadOrigins origins) {
        stage = new Open(Objects.requireNonNull(source));
        this.origins = Objects.requireNonNull(origins);
        budget = new WrittenBudget(limits.maxWrittenCodePoints());
    }

    @Override
    public int read(char[] target, int offset, int length) throws IOException {
        if (stage == Inactive.CLOSED) {
            throw new IOException("reader is closed");
        }
        Objects.checkFromIndexSize(offset, length, target.length);
        if (length == 0) {
            return 0;
        }
        int written = 0;
        if (pendingLowSurrogate != 0) {
            target[offset] = pendingLowSurrogate;
            pendingLowSurrogate = 0;
            written++;
        }
        if (stage instanceof Open open) {
            while (written < length) {
                long decoded = decodeNext(open.source());
                if (decoded < 0) {
                    origins.endDecodedInput();
                    if (decoded == Utf8CodePoints.INVALID) {
                        boundary = new ReadFault(JsonFailure.INVALID_UTF8, origins.offset());
                    }
                    stage = Inactive.PREFIX_COMPLETE;
                    break;
                }
                if (!budget.take(1)) {
                    boundary = new ReadFault(JsonFailure.TEXT_LENGTH, origins.offset());
                    stage = Inactive.PREFIX_COMPLETE;
                    break;
                }
                int codePoint = Utf8CodePoints.codePoint(decoded);
                origins.acceptCodePoint(codePoint, inputStart + inputIndex);
                if (codePoint <= Character.MAX_VALUE) {
                    target[offset + written++] = (char) codePoint;
                } else {
                    target[offset + written++] = Character.highSurrogate(codePoint);
                    char lowSurrogate = Character.lowSurrogate(codePoint);
                    if (written == length) {
                        pendingLowSurrogate = lowSurrogate;
                    } else {
                        target[offset + written++] = lowSurrogate;
                    }
                }
            }
        }
        if (written != 0) {
            return written;
        }
        stage = Inactive.END_DELIVERED;
        return END;
    }

    @Override
    public void close() {
        stage = Inactive.CLOSED;
        pendingLowSurrogate = 0;
    }

    @Nullable
    ReadFault boundary() {
        return boundary;
    }

    boolean endDelivered() {
        return stage == Inactive.END_DELIVERED;
    }

    private long decodeNext(Utf8ChunkSource source) {
        if (inputIndex == inputLength && !refill(source)) {
            return END;
        }
        long decoded = Utf8CodePoints.decode(input, inputIndex, inputLength);
        if (decoded == Utf8CodePoints.INCOMPLETE) {
            return decodeAcrossChunks(source);
        }
        if (decoded >= 0) {
            inputIndex += Utf8CodePoints.byteLength(decoded);
        }
        return decoded;
    }

    private long decodeAcrossChunks(Utf8ChunkSource source) {
        int prefixLength = inputLength - inputIndex;
        System.arraycopy(input, inputIndex, scratch, 0, prefixLength);
        while (refill(source)) {
            int copied = Math.min(inputLength, scratch.length - prefixLength);
            System.arraycopy(input, 0, scratch, prefixLength, copied);
            long decoded = Utf8CodePoints.decode(scratch, 0, prefixLength + copied);
            if (decoded == Utf8CodePoints.INVALID) {
                return decoded;
            }
            if (decoded >= 0) {
                inputIndex = Utf8CodePoints.byteLength(decoded) - prefixLength;
                return decoded;
            }
            prefixLength += copied;
        }
        return Utf8CodePoints.INVALID;
    }

    private boolean refill(Utf8ChunkSource source) {
        inputStart += inputLength;
        inputLength = source.read(input);
        inputIndex = 0;
        if (inputLength < 0 || inputLength > input.length) {
            throw new IllegalStateException("chunk length is out of range");
        }
        return inputLength != 0;
    }
}
