package org.libprunus.crypto.zip.fixture

import groovy.transform.CompileStatic

@CompileStatic
class ZeroInputStream extends InputStream {
    private long remaining

    ZeroInputStream(long length) {
        this.remaining = length
    }

    @Override
    int read() {
        if (remaining == 0L) {
            return -1
        }
        remaining--
        return 0
    }

    @Override
    int read(byte[] buffer, int offset, int length) {
        if (remaining == 0L) {
            return -1
        }
        int count = (int) Math.min(length, remaining)
        Arrays.fill(buffer, offset, offset + count, (byte) 0)
        remaining -= count
        return count
    }
}
