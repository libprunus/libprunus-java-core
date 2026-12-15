package org.libprunus.ai.client;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.catalog.ModelDescription;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.protocol.SingleCallProjection;
import org.libprunus.ai.wire.FrozenRequest;

public final class FrozenCall {
    private final FrozenRequest request;
    final SingleCallProjection.Input input;
    private final ModelDescription description;
    final SingleCallProjection.Encoding.Encoded encoding;
    private final PreparedDecoding decoding;
    private final AtomicBoolean claimed = new AtomicBoolean();
    final int maximumBytes;
    private final Object countLock = new Object();
    private volatile @Nullable InputTokenCountPreparation countPreparation;

    record Binding(ModelDescription description, SingleCallProjection.Input input, PreparedDecoding decoding) {}

    FrozenCall(
            Binding binding, FrozenRequest request, SingleCallProjection.Encoding.Encoded encoding, int maximumBytes) {
        description = binding.description();
        this.request = request;
        input = binding.input();
        this.encoding = encoding;
        decoding = binding.decoding();
        this.maximumBytes = maximumBytes;
    }

    InputTokenCountPreparation prepareCount(ConstructionBounds bounds) {
        var result = countPreparation;
        if (result == null) {
            synchronized (countLock) {
                result = countPreparation;
                if (result == null) {
                    result = CountPreparation.prepare(this, bounds);
                    countPreparation = result;
                }
            }
        }
        return result;
    }

    public ModelDescription description() {
        return description;
    }

    public FrozenRequest request() {
        return request;
    }

    public Optional<Instant> notAfter() {
        return input.request().notAfter();
    }

    public PreparedDecoding decoding() {
        return decoding;
    }

    boolean claim() {
        return claimed.compareAndSet(false, true);
    }
}
