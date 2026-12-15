package org.libprunus.core.plugin.aot.io;

import java.io.IOException;

public final class ResourceLimitExceededException extends IOException {

    public ResourceLimitExceededException(String message) {
        super(message);
    }
}
