package org.libprunus.ai.credential.fixture

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE

import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.libprunus.ai.client.fixture.ClientWindow

final class PublicationTestBarrier {
    private static final Duration WORKER_COMPLETION_MARGIN = Duration.ofSeconds(5)

    // A worker can spend the transport's entire close budget before returning.
    static final Duration WATCHDOG = PROFILE.publicationCloseTimeout().plus(WORKER_COMPLETION_MARGIN)

    private PublicationTestBarrier() {
    }

    static <T> T awaitResult(Future<T> task, String phase) {
        try {
            task.get(WATCHDOG.toNanos(), TimeUnit.NANOSECONDS)
        } catch (TimeoutException ignored) {
            throw new TimeoutException("Timed out waiting for ${phase}".toString())
        }
    }

    static void awaitSignal(CountDownLatch latch, String signal) {
        if (!latch.await(ClientWindow.WAIT.toNanos(), TimeUnit.NANOSECONDS)) {
            throw new TimeoutException("Timed out waiting for ${signal}".toString())
        }
    }
}
