package org.libprunus.ai.catalog;

import java.nio.charset.StandardCharsets;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.bytes.Bytes;

public enum CacheBoundary {
    VERSION("version"),
    BASE("base"),
    PRIOR_HISTORY("prior_history"),
    CURRENT_HISTORY("current_history");

    private final String spelling;
    private final Bytes spellingBytes;

    CacheBoundary(String spelling) {
        this.spelling = spelling;
        this.spellingBytes = Bytes.copyOf(spelling.getBytes(StandardCharsets.UTF_8));
    }

    @NotApi
    public Bytes spellingBytes() {
        return spellingBytes;
    }

    @NotApi
    public String spelling() {
        return spelling;
    }
}
