package org.libprunus.document.archive;

import java.io.IOException;
import java.util.function.BooleanSupplier;

final class ArchiveCancelled extends IOException {
    static void check(BooleanSupplier cancelled) throws ArchiveCancelled {
        if (cancelled.getAsBoolean()) {
            throw new ArchiveCancelled();
        }
    }

    @Override
    public Throwable fillInStackTrace() {
        return this;
    }
}
