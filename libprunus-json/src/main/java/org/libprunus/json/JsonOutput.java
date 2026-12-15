package org.libprunus.json;

import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.bytes.Bytes;

public final class JsonOutput {

    private sealed interface Mode permits BytesOnly, BytesAndDigest, DigestOnly {}

    private record BytesOnly(ByteSink bytes) implements Mode {}

    private record BytesAndDigest(ByteSink bytes, Utf8Sink digestSink) implements Mode {}

    private record DigestOnly(Utf8Sink digestSink) implements Mode {}

    private final Mode mode;
    private long remainingBytes;
    private @Nullable Sha256Sink digest;

    private JsonOutput(Mode mode, long maximumBytes) {
        this.mode = mode;
        remainingBytes = maximumBytes;
    }

    public static JsonOutput bytes() {
        return bytes(Bytes.MAXIMUM_SIZE);
    }

    public static JsonOutput bytes(int maximumBytes) {
        return new JsonOutput(new BytesOnly(new OwnedByteSink(maximumBytes)), maximumBytes);
    }

    public static JsonOutput bytesAndDigest(Sha256Sink digest) {
        return bytesAndDigest(digest, Bytes.MAXIMUM_SIZE);
    }

    public static JsonOutput bytesAndDigest(Sha256Sink digest, int maximumBytes) {
        JsonOutput output =
                new JsonOutput(new BytesAndDigest(new OwnedByteSink(maximumBytes), digest.bindOutput()), maximumBytes);
        output.digest = digest;
        return output;
    }

    public static JsonOutput digestOnly(Sha256Sink digest) {
        JsonOutput output = withDigestSink(digest.bindOutput());
        output.digest = digest;
        return output;
    }

    public Optional<Bytes> finishDigest() {
        return Optional.ofNullable(digest).map(Sha256Sink::finish);
    }

    public void limitTo(int maximumBytes) {
        remainingBytes = Math.min(remainingBytes, maximumBytes);
    }

    static JsonOutput withBytes(ByteSink bytes) {
        return new JsonOutput(new BytesOnly(Objects.requireNonNull(bytes)), Bytes.MAXIMUM_SIZE);
    }

    static JsonOutput withBytesAndDigestSink(ByteSink bytes, Utf8Sink digestSink) {
        return new JsonOutput(
                new BytesAndDigest(Objects.requireNonNull(bytes), Objects.requireNonNull(digestSink)),
                Bytes.MAXIMUM_SIZE);
    }

    static JsonOutput withDigestSink(Utf8Sink digestSink) {
        return new JsonOutput(new DigestOnly(Objects.requireNonNull(digestSink)), Long.MAX_VALUE);
    }

    boolean permitsBytes(int length) {
        return length <= remainingBytes;
    }

    boolean write(byte[] utf8, int length) {
        return switch (mode) {
            case BytesOnly bytes -> writeBytes(bytes.bytes(), utf8, length);
            case BytesAndDigest both -> {
                if (!writeBytes(both.bytes(), utf8, length)) {
                    yield false;
                }
                both.digestSink().write(utf8, length);
                yield true;
            }
            case DigestOnly digestOnly -> {
                if (!permitsBytes(length)) {
                    yield false;
                }
                remainingBytes -= length;
                digestOnly.digestSink().write(utf8, length);
                yield true;
            }
        };
    }

    private boolean writeBytes(ByteSink bytes, byte[] utf8, int length) {
        if (length > remainingBytes) {
            return false;
        }
        bytes.write(utf8, length);
        remainingBytes -= length;
        return true;
    }

    JsonWriteResult complete() {
        return switch (mode) {
            case BytesOnly bytes -> new JsonWriteResult.Written(bytes.bytes().seal());
            case BytesAndDigest both -> new JsonWriteResult.Written(both.bytes().seal());
            case DigestOnly ignored -> new JsonWriteResult.Digested();
        };
    }
}
