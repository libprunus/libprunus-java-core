package org.libprunus.core.log.runtime;

import org.libprunus.core.annotation.NotApi;

public record LogRuntimeConfig(boolean enabled) {

    @NotApi
    public static final LogRuntimeConfig DEFAULT = new LogRuntimeConfig(true);
}
