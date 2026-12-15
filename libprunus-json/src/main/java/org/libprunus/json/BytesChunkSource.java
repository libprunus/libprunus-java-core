package org.libprunus.json;

import java.nio.ByteBuffer;
import org.libprunus.core.bytes.Bytes;

final class BytesChunkSource implements Utf8ChunkSource {

    private final ByteBuffer source;

    BytesChunkSource(Bytes utf8) {
        source = utf8.asReadOnlyBuffer();
    }

    @Override
    public int read(byte[] target) {
        int length = Math.min(source.remaining(), target.length);
        source.get(target, 0, length);
        return length;
    }
}
