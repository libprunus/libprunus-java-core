package org.libprunus.json

import org.libprunus.core.bytes.Bytes

// Hand-written because the emitter reuses one scratch array for every write, so each slice must be copied when received
class RecordingByteSink implements ByteSink {

    final List<byte[]> slices = []
    int sealCalls
    private final List<String> journal

    RecordingByteSink(List<String> journal) {
        this.journal = journal
    }

    @Override
    void write(byte[] utf8, int length) {
        slices << Arrays.copyOf(utf8, length)
        journal << "bytes:write:${length}".toString()
    }

    @Override
    Bytes seal() {
        sealCalls++
        Bytes.copyOf(received())
    }

    List<Integer> sliceLengths() {
        slices*.length
    }

    byte[] received() {
        def collected = new ByteArrayOutputStream()
        slices.each { collected.write(it, 0, it.length) }
        collected.toByteArray()
    }
}
