package org.libprunus.ai.http;

import java.util.concurrent.Future;
import org.apache.hc.client5.http.async.AsyncExecRuntime;
import org.jspecify.annotations.Nullable;

final class ExchangeCleanup {
    private ExchangeCleanup() {}

    static void discardEndpoint(@Nullable AsyncExecRuntime runtime, @Nullable Future<?> pending) {
        try {
            if (runtime != null) {
                runtime.discardEndpoint();
            }
        } finally {
            cancel(pending, true);
        }
    }

    static void cancel(@Nullable Future<?> task, boolean interrupt) {
        if (task != null) {
            task.cancel(interrupt);
        }
    }
}
