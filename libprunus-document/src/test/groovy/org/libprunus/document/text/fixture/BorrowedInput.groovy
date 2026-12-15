package org.libprunus.document.text.fixture

final class BorrowedInput extends InputStream {
    final byte[] content
    int maximumChunk = Integer.MAX_VALUE
    int failureAt = -1
    final IOException failure = new IOException('Source unavailable')
    int consumed
    int endProbes
    boolean closed

    BorrowedInput(byte[] content) {
        this.content = content
    }

    @Override
    int read() {
        int count = availableChunk(1)
        count < 0 ? -1 : Byte.toUnsignedInt(content[consumed++])
    }

    @Override
    int read(byte[] buffer, int offset, int length) {
        if (length == 0) return 0
        int count = availableChunk(length)
        if (count > 0) {
            System.arraycopy(content, consumed, buffer, offset, count)
            consumed += count
        }
        count
    }

    private int availableChunk(int length) {
        if (closed) throw new IOException('Input already closed')
        if (consumed == failureAt) throw failure
        if (consumed == content.length) {
            endProbes++
            return -1
        }
        int end = failureAt < 0 ? content.length : Math.min(content.length, failureAt)
        Math.min(Math.min(length, maximumChunk), end - consumed)
    }

    @Override
    void close() {
        closed = true
    }
}
