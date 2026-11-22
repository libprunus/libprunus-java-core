package org.libprunus.file.fixture

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.FileSystem
import java.nio.file.OpenOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.FileAttribute
import java.nio.file.spi.FileSystemProvider

final class OfficeCandidateFixtures {
    static int centralOffset(byte[] bytes) {
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(bytes.length - 6)
    }

    static byte[] comments(Map<String, byte[]> parts, int candidates) {
        byte[] ordinary = OfficeFileFixtures.zip(parts)
        int ending = ordinary.length - 22
        int directoryOffset = centralOffset(ordinary)
        byte[] bytes = Arrays.copyOf(ordinary, ordinary.length + 22 * candidates)
        def buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putShort(ending + 20, (short) (22 * candidates))
        for (int index = 0; index < candidates; index++) {
            int offset = ordinary.length + 22 * index
            buffer.putInt(offset, 0x06054b50)
            buffer.putShort(offset + 8, (short) parts.size())
            buffer.putShort(offset + 10, (short) parts.size())
            buffer.putInt(offset + 12, offset - directoryOffset)
            buffer.putInt(offset + 16, directoryOffset)
            buffer.putShort(offset + 20, (short) (bytes.length - offset - 22))
        }
        bytes
    }

    static ReadFailure failAt(Path file, long offset, IOException failure) {
        def channel = new BoundaryChannel(original: FileChannel.open(file, StandardOpenOption.READ),
                failureOffset: offset, failure: failure)
        def provider = new BoundaryProvider(original: file.fileSystem.provider(), channel: channel)
        def system = new BoundarySystem(original: file.fileSystem, boundaryProvider: provider)
        new ReadFailure(new BoundaryPath(original: file, boundarySystem: system), channel)
    }

    static final class ReadFailure {
        final Path path
        final BoundaryChannel channel

        ReadFailure(Path path, BoundaryChannel channel) {
            this.path = path
            this.channel = channel
        }
    }

    static final class BoundaryChannel extends FileChannel {
        @Delegate FileChannel original
        long failureOffset
        IOException failure
        boolean failed
        int afterFailureReads
        long failurePosition = -1

        @Override
        int read(ByteBuffer target, long position) throws IOException {
            if (failed) {
                afterFailureReads++
                throw failure
            }
            if (position == failureOffset) {
                failed = true
                failurePosition = position
                throw failure
            }
            original.read(target, position)
        }

        @Override
        protected void implCloseChannel() throws IOException {
            original.close()
        }
    }

    private static final class BoundaryProvider extends FileSystemProvider {
        @Delegate FileSystemProvider original
        FileChannel channel

        @Override
        FileChannel newFileChannel(Path path, Set<? extends OpenOption> options, FileAttribute<?>... attributes) {
            channel
        }
    }

    private static final class BoundarySystem extends FileSystem {
        @Delegate FileSystem original
        FileSystemProvider boundaryProvider

        @Override
        FileSystemProvider provider() { boundaryProvider }
    }

    private static final class BoundaryPath implements Path {
        @Delegate Path original
        FileSystem boundarySystem

        @Override
        FileSystem getFileSystem() { boundarySystem }
    }
}
