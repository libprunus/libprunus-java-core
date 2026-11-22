package org.libprunus.crypto.zip.fixture

class TrackingInputStream extends ByteArrayInputStream {
    boolean closed

    TrackingInputStream(byte[] content) {
        super(content)
    }

    @Override
    void close() {
        closed = true
        super.close()
    }
}
