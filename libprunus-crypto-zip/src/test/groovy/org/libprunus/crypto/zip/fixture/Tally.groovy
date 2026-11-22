package org.libprunus.crypto.zip.fixture

import groovy.transform.CompileStatic
import java.util.zip.CRC32

@CompileStatic
class Tally extends OutputStream {
    private final CRC32 crc = new CRC32()
    long length

    @Override
    void write(int value) {
        crc.update(value)
        length++
    }

    @Override
    void write(byte[] buffer, int offset, int count) {
        crc.update(buffer, offset, count)
        length += count
    }

    long getChecksum() {
        return crc.value
    }
}
