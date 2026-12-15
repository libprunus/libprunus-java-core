package org.libprunus.ai.http;

import java.nio.ByteBuffer;
import java.util.concurrent.Future;
import org.apache.hc.core5.http.nio.CapacityChannel;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.bytes.BytesBuilder;

final class ResponseBodyPause {

    @Nullable
    Future<?> acquisition;

    @Nullable
    CapacityChannel capacity;

    boolean endOfStream;
    private @Nullable BytesBuilder buffered;

    int bufferedBytes() {
        return buffered == null ? 0 : buffered.size();
    }

    void retain(ByteBuffer bytes) {
        if (buffered == null) {
            buffered = BytesBuilder.withCapacityHint(bytes.remaining());
        }
        buffered.append(bytes);
    }

    @Nullable
    ByteBuffer takeBuffered() {
        var retained = buffered;
        buffered = null;
        return retained == null ? null : retained.seal().asReadOnlyBuffer();
    }

    void discard() {
        buffered = null;
        capacity = null;
    }

    void cancel() {
        var pending = acquisition;
        acquisition = null;
        discard();
        if (pending != null) {
            pending.cancel(true);
        }
    }
}
