package org.libprunus.json

final class RecordingChunkSource implements Utf8ChunkSource {

    private final Iterator<byte[]> chunks
    private byte[] pending = new byte[0]
    private int pendingOffset

    final List<Integer> targetLengths = []
    final List<Integer> returnedCounts = []

    RecordingChunkSource(Iterator<byte[]> chunks) {
        this.chunks = chunks
    }

    static RecordingChunkSource of(List<byte[]> chunks) {
        new RecordingChunkSource(chunks.iterator())
    }

    static RecordingChunkSource splitEvery(byte[] content, int chunkSize) {
        List<byte[]> parts = []
        for (int start = 0; start < content.length; start += chunkSize) {
            parts << Arrays.copyOfRange(content, start, Math.min(content.length, start + chunkSize))
        }
        of(parts)
    }

    static RecordingChunkSource splitAt(byte[] content, int splitIndex) {
        of([
            Arrays.copyOfRange(content, 0, splitIndex),
            Arrays.copyOfRange(content, splitIndex, content.length)
        ].findAll { byte[] part -> part.length > 0 })
    }

    @Override
    int read(byte[] target) {
        targetLengths << target.length
        while (pendingOffset >= pending.length && chunks.hasNext()) {
            pending = chunks.next()
            pendingOffset = 0
        }
        int count = Math.min(target.length, pending.length - pendingOffset)
        System.arraycopy(pending, pendingOffset, target, 0, count)
        pendingOffset += count
        returnedCounts << count
        count
    }

    int readCalls() {
        returnedCounts.size()
    }

    long bytesReturned() {
        returnedCounts.sum(0L) as long
    }

    int largestReturn() {
        returnedCounts.max() ?: 0
    }
}
