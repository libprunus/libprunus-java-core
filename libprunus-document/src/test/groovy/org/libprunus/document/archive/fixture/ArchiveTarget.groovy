package org.libprunus.document.archive.fixture

final class ArchiveTarget extends OutputStream {
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream()
    int limit = Integer.MAX_VALUE
    int closes
    final IOException failure = new IOException("archive capacity reached")

    @Override
    void write(int value) {
        if (size() == limit) {
            throw failure
        }
        bytes.write(value)
    }

    @Override
    void write(byte[] data, int offset, int length) {
        int accepted = Math.min(length, limit - size())
        if (accepted > 0) {
            bytes.write(data, offset, accepted)
        }
        if (accepted < length) {
            throw failure
        }
    }

    int size() {
        bytes.size()
    }

    byte[] toByteArray() {
        bytes.toByteArray()
    }

    @Override
    void close() {
        closes++
    }
}
