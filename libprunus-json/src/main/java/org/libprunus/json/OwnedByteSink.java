package org.libprunus.json;

import org.libprunus.core.bytes.Bytes;
import org.libprunus.core.bytes.BytesBuilder;

final class OwnedByteSink implements ByteSink {

    private final BytesBuilder builder;

    OwnedByteSink(int maximumBytes) {
        builder = BytesBuilder.withCapacityHint(0, maximumBytes);
    }

    @Override
    public void write(byte[] utf8, int length) {
        builder.append(utf8, 0, length);
    }

    @Override
    public Bytes seal() {
        return builder.seal();
    }
}
