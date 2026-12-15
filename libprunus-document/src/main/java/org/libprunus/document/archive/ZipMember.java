package org.libprunus.document.archive;

import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.Objects;

public record ZipMember(long size, InputStream content, LocalDateTime modified) {
    private static final LocalDateTime STABLE_TIME = LocalDateTime.of(2000, 1, 1, 0, 0);

    public ZipMember(long size, InputStream content) {
        this(size, content, STABLE_TIME);
    }

    public ZipMember {
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(modified, "modified");
    }
}
