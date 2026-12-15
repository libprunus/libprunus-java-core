package org.libprunus.document.mail;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.NonWritableChannelException;
import java.nio.channels.ReadableByteChannel;
import java.nio.channels.WritableByteChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.libprunus.file.CompoundFileInspection;

final class MailImage extends FileChannel implements CompoundFileInspection.Checkpoint {
    private static final int SEGMENT_SIZE = 16 * 1024;
    private final List<byte[]> segments = new ArrayList<>();
    private final MailCollector collector;
    private long length;
    private long cursor;

    MailImage(MailInput input, MailCollector collector) throws IOException {
        this.collector = collector;
        long allowance = collector.budget().maximumInputBytes();
        while (length < allowance) {
            check();
            byte[] segment = new byte[(int) Math.min(SEGMENT_SIZE, allowance - length)];
            int count = input.readNBytes(segment, 0, segment.length);
            if (count > 0) {
                if (segments.size() == Integer.MAX_VALUE) {
                    throw MailCollector.refuse(MailReading.Reason.COMPLEXITY_LIMIT);
                }
                segments.add(segment);
                length += count;
            }
            if (count < segment.length) return;
        }
        if (input.read() != -1) throw MailCollector.refuse(MailReading.Reason.INPUT_LIMIT);
    }

    @Override
    public void check() throws ClosedChannelException {
        if (!isOpen()) throw new ClosedChannelException();
        collector.check();
    }

    @Override
    public int read(ByteBuffer destination, long position) throws IOException {
        check();
        if (position < 0) throw new IllegalArgumentException();
        if (!destination.hasRemaining()) return 0;
        if (position >= length) return -1;
        int count = (int) Math.min(length - position, destination.remaining());
        int remaining = count;
        while (remaining > 0) {
            check();
            byte[] segment = segments.get(Math.toIntExact(position / SEGMENT_SIZE));
            int offset = (int) (position % SEGMENT_SIZE);
            int copied = Math.min(segment.length - offset, remaining);
            destination.put(segment, offset, copied);
            position += copied;
            remaining -= copied;
        }
        return count;
    }

    @Override
    public int read(ByteBuffer destination) throws IOException {
        int count = read(destination, cursor);
        if (count > 0) cursor += count;
        return count;
    }

    @Override
    public long read(ByteBuffer[] destinations, int offset, int length) throws IOException {
        check();
        Objects.checkFromIndexSize(offset, length, destinations.length);
        long total = 0;
        for (int index = offset; index < offset + length; index++) {
            int count = read(destinations[index]);
            if (count < 0) return total == 0 ? -1 : total;
            total += count;
        }
        return total;
    }

    @Override
    public long position() throws IOException {
        check();
        return cursor;
    }

    @Override
    public FileChannel position(long position) throws IOException {
        check();
        if (position < 0) throw new IllegalArgumentException();
        cursor = position;
        return this;
    }

    @Override
    public long size() throws IOException {
        check();
        return length;
    }

    @Override
    protected void implCloseChannel() {
        segments.clear();
    }

    @Override
    public int write(ByteBuffer source) {
        throw new NonWritableChannelException();
    }

    @Override
    public int write(ByteBuffer source, long position) {
        throw new NonWritableChannelException();
    }

    @Override
    public long write(ByteBuffer[] sources, int offset, int length) {
        throw new NonWritableChannelException();
    }

    @Override
    public FileChannel truncate(long size) {
        throw new NonWritableChannelException();
    }

    @Override
    public void force(boolean metadata) {
        throw new UnsupportedOperationException();
    }

    @Override
    public long transferTo(long position, long count, WritableByteChannel target) {
        throw new UnsupportedOperationException();
    }

    @Override
    public long transferFrom(ReadableByteChannel source, long position, long count) {
        throw new NonWritableChannelException();
    }

    @Override
    public java.nio.MappedByteBuffer map(MapMode mode, long position, long size) {
        throw new UnsupportedOperationException();
    }

    @Override
    public FileLock lock(long position, long size, boolean shared) {
        throw new UnsupportedOperationException();
    }

    @Override
    public FileLock tryLock(long position, long size, boolean shared) {
        throw new UnsupportedOperationException();
    }
}
