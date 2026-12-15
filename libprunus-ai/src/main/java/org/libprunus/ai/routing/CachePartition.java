package org.libprunus.ai.routing;

import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.ConstructionBounds.requireLength;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.ConstructionBounds;
import org.libprunus.ai.construction.Validation.BoundRefusal;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;

public final class CachePartition {

    private static final BoundRefusal PARTITION_BYTES =
            BoundRefusal.withMessage(DEFAULT, RefusalRule.LIMIT_EXCEEDED, "Cache partition exceeds the byte limit");

    private final Bytes value;

    private CachePartition(Bytes value) {
        this.value = value;
    }

    public static CachePartition of(Bytes value) {
        return of(value, PROFILE);
    }

    public static CachePartition of(Bytes value, ConstructionBounds bounds) {
        requireBounds(bounds);
        require(value, "cache partition", DEFAULT);
        requireLength(value.size(), "cache partition", bounds.partitionBytes(), PARTITION_BYTES);
        DEFAULT.requireNonempty(value.size() != 0, "cache partition");
        return new CachePartition(value);
    }

    @NotApi
    public static CachePartition requireForReuse(Optional<CachePartition> partition) {
        return require(partition, "cache partition option", DEFAULT)
                .orElseThrow(() -> DEFAULT.invalid(
                        RefusalRule.CONSTRAINT, "cache partition", "Cache partition is required for reuse"));
    }

    @NotApi
    public Bytes value() {
        return value;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof CachePartition partition && value.equals(partition.value);
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }

    @Override
    public String toString() {
        return "CachePartition";
    }
}
