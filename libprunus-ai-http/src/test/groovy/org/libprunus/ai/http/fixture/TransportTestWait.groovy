package org.libprunus.ai.http.fixture

import static java.util.concurrent.TimeUnit.NANOSECONDS

import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeoutException

final class TransportTestWait {
    static final Duration BUDGET = Duration.ofSeconds(5)
    static final Duration EXHAUSTED_AWAIT = Duration.ofMillis(50)

    static <T> T await(Future<T> task, String event = 'transport result', long nanos = BUDGET.toNanos()) {
        try {
            task.get(nanos, NANOSECONDS)
        } catch (TimeoutException failure) {
            throw new AssertionError("Wait budget exhausted for ${event}".toString(), failure)
        }
    }

    static void await(CountDownLatch latch, String event) {
        if (!latch.await(BUDGET.toNanos(), NANOSECONDS)) {
            throw new AssertionError("Wait budget exhausted for ${event}".toString())
        }
    }

    static <T> T withinBudget(String event, Callable<T> action) {
        def task = new FutureTask<T>(action)
        Thread.startVirtualThread(task)
        try {
            await(task, event)
        } catch (ExecutionException failure) {
            throw failure.cause
        } finally {
            task.cancel(true)
        }
    }

    static void closeWithinBudget(AutoCloseable resource) {
        if (resource != null) {
            withinBudget('transport close', { resource.close(); null } as Callable<Void>)
        }
    }

    static void stopWorkers(ExecutorService workers, long nanos = BUDGET.toNanos()) {
        if (workers == null) {
            return
        }
        workers.shutdownNow()
        if (!workers.awaitTermination(nanos, NANOSECONDS)) {
            throw new AssertionError('Wait budget exhausted for fixture workers')
        }
    }
}
