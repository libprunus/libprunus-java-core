package org.libprunus.file.fixture

import java.nio.ByteBuffer
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.ReadableByteChannel
import java.nio.channels.WritableByteChannel

final class PrefixThenFailureChannel extends FileChannel {
    private enum ReadState { PREFIX, FAILED }

    static final int PREFIX_LENGTH = 3

    private final FileChannel source
    private final IOException failure
    private ReadState state = ReadState.PREFIX
    int prefixBytesRead
    int readsAfterFailure
    long failurePosition = -1

    PrefixThenFailureChannel(FileChannel source, IOException failure) {
        this.source = source
        this.failure = failure
    }

    @Override
    int read(ByteBuffer target, long position) throws IOException {
        if (state == ReadState.FAILED) {
            readsAfterFailure++
            throw failure
        }
        if (position >= PREFIX_LENGTH) {
            state = ReadState.FAILED
            failurePosition = position
            throw failure
        }
        int originalLimit = target.limit()
        target.limit(target.position() + (int) Math.min(target.remaining(), PREFIX_LENGTH - position))
        try {
            int count = source.read(target, position)
            if (count > 0) prefixBytesRead += count
            return count
        } finally {
            target.limit(originalLimit)
        }
    }

    @Override
    long size() throws IOException { source.size() }

    @Override
    protected void implCloseChannel() throws IOException { source.close() }

    @Override
    int read(ByteBuffer target) { throw new UnsupportedOperationException() }

    @Override
    long read(ByteBuffer[] targets, int offset, int length) { throw new UnsupportedOperationException() }

    @Override
    int write(ByteBuffer source) { throw new UnsupportedOperationException() }

    @Override
    long write(ByteBuffer[] sources, int offset, int length) { throw new UnsupportedOperationException() }

    @Override
    int write(ByteBuffer source, long position) { throw new UnsupportedOperationException() }

    @Override
    long position() { throw new UnsupportedOperationException() }

    @Override
    FileChannel position(long position) { throw new UnsupportedOperationException() }

    @Override
    FileChannel truncate(long size) { throw new UnsupportedOperationException() }

    @Override
    void force(boolean metadata) { throw new UnsupportedOperationException() }

    @Override
    long transferTo(long position, long count, WritableByteChannel target) { throw new UnsupportedOperationException() }

    @Override
    long transferFrom(ReadableByteChannel source, long position, long count) { throw new UnsupportedOperationException() }

    @Override
    MappedByteBuffer map(FileChannel.MapMode mode, long position, long size) { throw new UnsupportedOperationException() }

    @Override
    FileLock lock(long position, long size, boolean shared) { throw new UnsupportedOperationException() }

    @Override
    FileLock tryLock(long position, long size, boolean shared) { throw new UnsupportedOperationException() }
}
