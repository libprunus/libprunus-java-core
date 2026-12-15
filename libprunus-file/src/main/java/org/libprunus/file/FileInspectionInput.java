package org.libprunus.file;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Objects;

final class FileInspectionInput implements AutoCloseable {
    private enum Ownership {
        OWNED,
        BORROWED
    }

    private static final Runnable NO_CHECKPOINT = () -> {};
    private final Ownership ownership;
    private final FileChannel channel;
    private final FileInspectionBudget budget;
    private final long size;
    private final Runnable checkpoint;

    FileInspectionInput(Path file, FileInspectionBudget budget) throws IOException {
        this(file, budget, NO_CHECKPOINT);
    }

    FileInspectionInput(Path file, FileInspectionBudget budget, Runnable checkpoint) throws IOException {
        this(FileChannel.open(file, StandardOpenOption.READ), budget, Ownership.OWNED, checkpoint);
    }

    FileInspectionInput(FileChannel file, FileInspectionBudget budget) throws IOException {
        this(file, budget, Ownership.BORROWED, NO_CHECKPOINT);
    }

    private FileInspectionInput(
            FileChannel channel, FileInspectionBudget budget, Ownership ownership, Runnable checkpoint)
            throws IOException {
        this.channel = channel;
        this.ownership = ownership;
        this.budget = budget;
        this.checkpoint = checkpoint;
        try {
            size = channel.size();
            budget.prepareFile(size);
        } catch (IOException | RuntimeException failure) {
            close();
            throw failure;
        }
    }

    void checkDirectoryVisit() throws IOException {
        if (channel instanceof CompoundFileInspection.Checkpoint visit) visit.check();
    }

    long size() {
        return size;
    }

    int read(long offset, byte[] destination, int start, int length) throws IOException {
        Objects.checkFromIndexSize(start, length, destination.length);
        return read(offset, ByteBuffer.wrap(destination, start, length));
    }

    int read(long offset, ByteBuffer destination) throws IOException {
        if (checkpoint != NO_CHECKPOINT) checkpoint.run();
        if (offset < 0 || offset > size) throw new EOFException("Inspection offset is outside the file");
        if (!destination.hasRemaining()) return 0;
        if (offset == size) return -1;
        if (budget.remainingPhysicalBytes() == 0) throw FileInspectionBudget.complexityExceeded();
        int limit = destination.limit();
        int bounded = (int) Math.min(Math.min(destination.remaining(), size - offset), budget.remainingPhysicalBytes());
        int read;
        destination.limit(destination.position() + bounded);
        try {
            read = channel.read(destination, offset);
        } finally {
            destination.limit(limit);
        }
        if (read < 0) throw new IOException("Inspected file was truncated");
        budget.consumePhysicalBytes(read);
        return read;
    }

    void readFully(long offset, byte[] destination, int start, int length) throws IOException {
        Objects.checkFromIndexSize(start, length, destination.length);
        if (offset < 0 || offset > size || length > size - offset) {
            throw new EOFException("Inspection range is outside the file");
        }
        int consumed = 0;
        while (consumed < length) {
            int read = read(offset + consumed, destination, start + consumed, length - consumed);
            if (read < 0) throw new IOException("Inspected file was truncated");
            consumed += read;
        }
    }

    InputStream stream() throws IOException {
        return stream(0, size);
    }

    InputStream documentStream() throws IOException {
        return stream(0, size, ReadKind.DOCUMENT);
    }

    InputStream stream(long offset, long length) throws IOException {
        return stream(offset, length, ReadKind.RAW);
    }

    private InputStream stream(long offset, long length, ReadKind kind) throws IOException {
        if (offset < 0 || length < 0 || offset > size || length > size - offset) {
            throw new EOFException("Inspection range is outside the file");
        }
        return new InputStream() {
            private long position = offset;
            private final long end = offset + length;
            private final byte[] single = new byte[1];

            @Override
            public int read() throws IOException {
                return read(single, 0, 1) < 0 ? -1 : single[0] & 255;
            }

            @Override
            public int read(byte[] bytes, int start, int count) throws IOException {
                Objects.checkFromIndexSize(start, count, bytes.length);
                if (count == 0) return 0;
                if (position == end) return -1;
                int wanted = (int) Math.min(count, end - position);
                switch (kind) {
                    case RAW -> {}
                    case DOCUMENT -> {
                        if (budget.remainingExpandedBytes() == 0) throw FileInspectionBudget.expansionExceeded();
                        wanted = (int) Math.min(wanted, budget.remainingExpandedBytes());
                    }
                }
                int read = FileInspectionInput.this.read(position, bytes, start, wanted);
                if (read > 0) {
                    switch (kind) {
                        case RAW -> {}
                        case DOCUMENT -> budget.consumeExpandedBytes(read);
                    }
                    position += read;
                }
                return read;
            }

            @Override
            public long skip(long count) throws IOException {
                if (count <= 0) return 0;
                byte[] discard = new byte[4096];
                long skipped = 0;
                long requested = Math.min(count, end - position);
                while (skipped < requested) {
                    int read = read(discard, 0, (int) Math.min(discard.length, requested - skipped));
                    if (read < 0) break;
                    skipped += read;
                }
                return skipped;
            }
        };
    }

    private enum ReadKind {
        RAW,
        DOCUMENT
    }

    @Override
    public void close() throws IOException {
        if (ownership == Ownership.OWNED) channel.close();
    }
}
