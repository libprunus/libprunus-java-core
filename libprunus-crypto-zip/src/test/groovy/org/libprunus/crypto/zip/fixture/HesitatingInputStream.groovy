package org.libprunus.crypto.zip.fixture

class HesitatingInputStream extends ByteArrayInputStream {
    private boolean hesitated

    HesitatingInputStream(byte[] content) {
        super(content)
    }

    @Override
    synchronized int read(byte[] buffer, int offset, int length) {
        if (!hesitated) {
            hesitated = true
            return 0
        }
        super.read(buffer, offset, length)
    }
}
