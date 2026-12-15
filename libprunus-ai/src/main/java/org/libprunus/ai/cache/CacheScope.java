package org.libprunus.ai.cache;

import static org.libprunus.ai.cache.encoding.FramedBytes.utf8;
import static org.libprunus.ai.construction.BuilderLifecycle.require;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Optional;
import org.libprunus.ai.cache.encoding.FramedBytes;
import org.libprunus.ai.identity.CacheDomain;
import org.libprunus.ai.routing.CachePartition;
import org.libprunus.core.bytes.Bytes;

final class CacheScope {

    private final Optional<CachePartition> partition;
    private final Bytes domain;

    private CacheScope(Optional<CachePartition> partition, Bytes domain) {
        this.partition = partition;
        this.domain = domain;
    }

    static CacheScope of(Optional<CachePartition> partition, CacheDomain domain) {
        return new CacheScope(
                require(partition, "cache partition option", DEFAULT),
                utf8(require(domain, "cache domain", DEFAULT).text()));
    }

    Bytes partitionBytes() {
        return partition.isPresent() ? partition.get().value() : FramedBytes.EMPTY;
    }

    Bytes requireReusePartition() {
        return CachePartition.requireForReuse(partition).value();
    }

    Bytes cacheDomainBytes() {
        return domain;
    }
}
