package org.libprunus.ai.http.fixture

import java.util.concurrent.CompletableFuture
import org.libprunus.ai.clock.CancellationRegistration
import org.libprunus.ai.clock.CancellationSignal

final class TransportCancellation implements CancellationSignal {
    private final CompletableFuture<Void> cancelled = new CompletableFuture<>()

    @Override
    boolean cancelled() {
        cancelled.isDone()
    }

    @Override
    CancellationRegistration onCancel(Runnable action) {
        def registered = cancelled.thenRun(action)
        return { registered.cancel(false) } as CancellationRegistration
    }

    void cancel() {
        cancelled.complete(null)
    }
}
