package org.libprunus.core.bytes;

import java.nio.ByteBuffer;
import java.util.Objects;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.ByteStorage.Operation;
import org.libprunus.core.bytes.ByteStorage.Rule;
import org.libprunus.core.text.Utf8;

public final class BytesBuilder {

    private sealed interface Stage permits Open, Sealed {}

    private static final class Open implements Stage {

        private final int maximumBytes;
        private byte[] storage;
        private int size;

        private Open(int capacityHint, int maximumBytes) {
            this.maximumBytes = maximumBytes;
            storage = new byte[capacityHint];
        }

        private void ensureCapacity(int additionalBytes) {
            if (additionalBytes > maximumBytes - size) {
                ByteStorage.refuse(BytesBuilder.class, Rule.BYTE_LIMIT, Operation.APPEND);
                throw new IllegalArgumentException("append would exceed the byte bound");
            }
            int required = size + additionalBytes;
            if (required <= storage.length) {
                return;
            }
            int grown = (int) Math.min(maximumBytes, Math.max(16L, 2L * storage.length));
            byte[] replacement = new byte[Math.max(required, grown)];
            System.arraycopy(storage, 0, replacement, 0, size);
            storage = replacement;
        }
    }

    private enum Sealed implements Stage {
        INSTANCE
    }

    private Stage stage;

    private BytesBuilder(Open open) {
        stage = open;
    }

    public static BytesBuilder withCapacityHint(int bytes) {
        return withCapacityHint(bytes, Bytes.MAXIMUM_SIZE);
    }

    public static BytesBuilder withCapacityHint(int bytes, int maximumBytes) {
        if (!ByteStorage.supportsMaximumBytes(maximumBytes)) {
            ByteStorage.refuse(BytesBuilder.class, Rule.BYTE_LIMIT_CONFIGURATION, Operation.WITH_CAPACITY_HINT);
            throw new IllegalArgumentException("maximumBytes out of range");
        }
        if (bytes < 0 || bytes > maximumBytes) {
            ByteStorage.refuse(BytesBuilder.class, Rule.BYTE_LIMIT, Operation.WITH_CAPACITY_HINT);
            throw new IllegalArgumentException("capacity hint out of range");
        }
        return new BytesBuilder(new Open(bytes, maximumBytes));
    }

    public void append(byte[] source, int offset, int length) {
        Open open = requireOpen(Operation.APPEND);
        try {
            Objects.checkFromIndexSize(offset, length, source.length);
        } catch (IndexOutOfBoundsException failure) {
            ByteStorage.refuse(BytesBuilder.class, Rule.SOURCE_RANGE, Operation.APPEND);
            throw failure;
        }
        open.ensureCapacity(length);
        System.arraycopy(source, offset, open.storage, open.size, length);
        open.size += length;
    }

    public void append(ByteBuffer source) {
        Open open = requireOpen(Operation.APPEND);
        int length = source.remaining();
        open.ensureCapacity(length);
        source.get(open.storage, open.size, length);
        open.size += length;
    }

    @NotApi
    public Utf8.Written appendLengthPrefixedUtf8(String text) {
        Open open = requireOpen(Operation.APPEND);
        var measured = new Utf8.Measured();
        if (Utf8.measureWithin(text, open.maximumBytes - open.size - Integer.BYTES, measured)
                instanceof Utf8.Refused refusal) {
            return refusal;
        }
        int length = measured.bytes();
        open.ensureCapacity(Integer.BYTES + length);
        open.storage[open.size] = (byte) (length >>> 24);
        open.storage[open.size + 1] = (byte) (length >>> 16);
        open.storage[open.size + 2] = (byte) (length >>> 8);
        open.storage[open.size + 3] = (byte) length;
        open.size = encodeInto(text, open.storage, open.size + Integer.BYTES);
        return Utf8.Complete.INSTANCE;
    }

    @NotApi
    public int size() {
        return requireOpen(Operation.SIZE).size;
    }

    public Bytes seal() {
        Open open = requireOpen(Operation.SEAL);
        Bytes bytes = Bytes.wrapOwned(open.storage, open.size);
        stage = Sealed.INSTANCE;
        return bytes;
    }

    private Open requireOpen(Operation operation) {
        return switch (stage) {
            case Open open -> open;
            case Sealed ignored -> {
                ByteStorage.refuse(BytesBuilder.class, Rule.BUILDER_SEALED, operation);
                throw new IllegalStateException("builder is sealed");
            }
        };
    }

    /** The text must already be measured well-formed and the target must hold its measured bytes. */
    private static int encodeInto(String text, byte[] target, int offset) {
        int position = offset;
        for (int index = 0; index < text.length(); ) {
            int scalar = text.codePointAt(index);
            index += Character.charCount(scalar);
            switch (Utf8.width(scalar)) {
                case 1 -> target[position++] = (byte) scalar;
                case 2 -> {
                    target[position++] = (byte) (0xC0 | scalar >>> 6);
                    target[position++] = (byte) (0x80 | scalar & 0x3F);
                }
                case 3 -> {
                    target[position++] = (byte) (0xE0 | scalar >>> 12);
                    target[position++] = (byte) (0x80 | scalar >>> 6 & 0x3F);
                    target[position++] = (byte) (0x80 | scalar & 0x3F);
                }
                default -> {
                    target[position++] = (byte) (0xF0 | scalar >>> 18);
                    target[position++] = (byte) (0x80 | scalar >>> 12 & 0x3F);
                    target[position++] = (byte) (0x80 | scalar >>> 6 & 0x3F);
                    target[position++] = (byte) (0x80 | scalar & 0x3F);
                }
            }
        }
        return position;
    }
}
