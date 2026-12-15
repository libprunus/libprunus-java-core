package org.libprunus.file;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.NonWritableChannelException;
import java.nio.channels.SeekableByteChannel;
import org.jspecify.annotations.Nullable;

final class OfficeZipChannel implements SeekableByteChannel {
    private final FileInspectionInput input;
    private final long size;
    private long position;
    private boolean open = true;
    private @Nullable IOException readFailure;

    OfficeZipChannel(FileInspectionInput input, OfficeZipEndRecords.Validated directory) {
        this.input = input;
        size = directory.endRecordOffset() + OfficeZipRecords.END_RECORD_BYTES;
    }

    @Override
    public int read(ByteBuffer destination) throws IOException {
        requireOpen();
        if (!destination.hasRemaining()) return 0;
        if (position >= size) return -1;
        int limit = destination.limit();
        int bounded = (int) Math.min(destination.remaining(), size - position);
        destination.limit(destination.position() + bounded);
        int count;
        try {
            count = input.read(position, destination);
        } catch (IOException failure) {
            readFailure = failure;
            throw failure;
        } finally {
            destination.limit(limit);
        }
        position += count;
        return count;
    }

    void verifyReadable() throws IOException {
        if (readFailure != null) throw readFailure;
    }

    @Override
    public long position() throws IOException {
        requireOpen();
        return position;
    }

    @Override
    public SeekableByteChannel position(long position) throws IOException {
        requireOpen();
        if (position < 0) throw new IllegalArgumentException("A channel position cannot be negative");
        this.position = position;
        return this;
    }

    @Override
    public long size() throws IOException {
        requireOpen();
        return size;
    }

    @Override
    public int write(ByteBuffer source) throws IOException {
        requireOpen();
        throw new NonWritableChannelException();
    }

    @Override
    public SeekableByteChannel truncate(long size) throws IOException {
        requireOpen();
        throw new NonWritableChannelException();
    }

    @Override
    public boolean isOpen() {
        return open;
    }

    @Override
    public void close() {
        open = false;
    }

    private void requireOpen() throws ClosedChannelException {
        if (!open) throw new ClosedChannelException();
    }
}
