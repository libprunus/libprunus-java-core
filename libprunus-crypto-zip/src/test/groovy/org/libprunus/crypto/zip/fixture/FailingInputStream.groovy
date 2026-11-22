package org.libprunus.crypto.zip.fixture

import static java.nio.charset.StandardCharsets.UTF_8

class FailingInputStream extends InputStream {
    private final InputStream prefix = new ByteArrayInputStream("partial".getBytes(UTF_8))
    private final Throwable failure

    FailingInputStream(Throwable failure) {
        this.failure = failure
    }

    @Override
    int read() {
        def next = prefix.read()
        if (next >= 0) {
            return next
        }
        throw failure
    }

    @Override
    int read(byte[] buffer, int offset, int length) {
        def count = prefix.read(buffer, offset, length)
        if (count >= 0) {
            return count
        }
        throw failure
    }
}
