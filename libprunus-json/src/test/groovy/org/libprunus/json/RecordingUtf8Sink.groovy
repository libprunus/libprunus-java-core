package org.libprunus.json

class RecordingUtf8Sink implements Utf8Sink {

    final List<byte[]> slices = []
    private final List<String> journal
    private final String label

    RecordingUtf8Sink(List<String> journal, String label) {
        this.journal = journal
        this.label = label
    }

    @Override
    void write(byte[] utf8, int length) {
        slices << Arrays.copyOf(utf8, length)
        journal << "${label}:write:${length}".toString()
    }

    byte[] received() {
        def collected = new ByteArrayOutputStream()
        slices.each { collected.write(it, 0, it.length) }
        collected.toByteArray()
    }
}
