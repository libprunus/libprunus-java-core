package org.libprunus.document.archive;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;
import java.util.function.BooleanSupplier;

final class ArchiveInput extends InputStream {
    private final InputStream content;
    private final BooleanSupplier cancelled;
    private long remaining;

    ArchiveInput(ZipMember member, BooleanSupplier cancelled) {
        content = member.content();
        remaining = member.size();
        this.cancelled = cancelled;
    }

    @Override
    public int read() throws IOException {
        ArchiveCancelled.check(cancelled);
        int value = content.read();
        if (remaining == 0) {
            return confirmEnd(value);
        }
        requireContent(value);
        remaining--;
        return value;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        Objects.checkFromIndexSize(offset, length, buffer.length);
        if (length == 0) {
            return 0;
        }
        ArchiveCancelled.check(cancelled);
        if (remaining == 0) {
            return confirmEnd(content.read());
        }
        int count = content.read(buffer, offset, (int) Math.min(remaining, length));
        requireContent(count);
        if (count == 0) {
            buffer[offset] = (byte) read();
            return 1;
        }
        remaining -= count;
        return count;
    }

    private static void requireContent(int read) throws LengthMismatch {
        if (read == -1) {
            throw new LengthMismatch();
        }
    }

    private static int confirmEnd(int read) throws LengthMismatch {
        if (read != -1) {
            throw new LengthMismatch();
        }
        return -1;
    }

    static final class LengthMismatch extends IOException {
        @Override
        public Throwable fillInStackTrace() {
            return this;
        }
    }
}
