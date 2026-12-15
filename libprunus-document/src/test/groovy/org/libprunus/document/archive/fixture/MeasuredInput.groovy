package org.libprunus.document.archive.fixture

final class MeasuredInput extends InputStream {
    private final byte[] content
    int consumed
    int attempts
    int eofReads
    int closes
    int blockSize = Integer.MAX_VALUE
    boolean hesitate
    int failAt = -1
    IOException failure = new IOException("member read failed")

    MeasuredInput(byte[] content) {
        this.content = content
    }

    @Override
    int read() {
        attempts++
        if (consumed == failAt) {
            throw failure
        }
        if (consumed == content.length) {
            eofReads++
            return -1
        }
        Byte.toUnsignedInt(content[consumed++])
    }

    @Override
    int read(byte[] target, int offset, int length) {
        attempts++
        if (consumed == failAt) {
            throw failure
        }
        if (hesitate) {
            hesitate = false
            return 0
        }
        if (consumed == content.length) {
            eofReads++
            return -1
        }
        int count = Math.min(Math.min(length, blockSize), content.length - consumed)
        if (consumed < failAt) {
            count = Math.min(count, failAt - consumed)
        }
        System.arraycopy(content, consumed, target, offset, count)
        consumed += count
        count
    }

    @Override
    void close() {
        closes++
    }
}
