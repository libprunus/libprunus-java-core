package org.libprunus.core.bytes;

import java.nio.ByteBuffer;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.ByteStorage.Operation;
import org.libprunus.core.bytes.ByteStorage.Rule;

public final class Bytes {

    @NotApi
    public static final int MAXIMUM_SIZE = 33_554_432;

    private final ByteBuffer content;

    private Bytes(ByteBuffer content) {
        this.content = content;
    }

    public static Bytes copyOf(byte[] source) {
        return copyOf(source, MAXIMUM_SIZE);
    }

    public static Bytes copyOf(byte[] source, int maximumBytes) {
        if (!ByteStorage.supportsMaximumBytes(maximumBytes)) {
            ByteStorage.refuse(Bytes.class, Rule.BYTE_LIMIT_CONFIGURATION, Operation.COPY_OF);
            throw new IllegalArgumentException("maximumBytes out of range");
        }
        int length = source.length;
        if (length > maximumBytes) {
            ByteStorage.refuse(Bytes.class, Rule.BYTE_LIMIT, Operation.COPY_OF);
            throw new IllegalArgumentException("Bytes length " + length + " exceeds the bound " + maximumBytes);
        }
        return new Bytes(ByteBuffer.wrap(source.clone()).asReadOnlyBuffer());
    }

    static Bytes wrapOwned(byte[] storage, int length) {
        return new Bytes(ByteBuffer.wrap(storage).slice(0, length).asReadOnlyBuffer());
    }

    public int size() {
        return content.limit();
    }

    public ByteBuffer asReadOnlyBuffer() {
        return content.asReadOnlyBuffer();
    }

    public byte[] toArray() {
        byte[] copy = new byte[content.limit()];
        content.get(0, copy);
        return copy;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof Bytes bytes && content.equals(bytes.content);
    }

    @Override
    public int hashCode() {
        return content.hashCode();
    }
}
