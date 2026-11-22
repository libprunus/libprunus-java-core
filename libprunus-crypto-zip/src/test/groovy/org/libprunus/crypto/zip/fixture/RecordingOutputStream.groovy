package org.libprunus.crypto.zip.fixture

class RecordingOutputStream extends ByteArrayOutputStream {
    boolean closed

    @Override
    void close() {
        closed = true
        super.close()
    }
}
