package org.libprunus.ai.credential.fixture

import static org.libprunus.ai.credential.fixture.PublicationTestBarrier.WATCHDOG

import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

final class FixtureWorkers implements AutoCloseable {
    private final List<Thread> workers = []
    private final List<CountDownLatch> releases = []

    static <Result> Result usingWorkers(Closure<Result> body) {
        def workers = new FixtureWorkers()
        try (workers) {
            return body.call(workers)
        }
    }

    static List<Object> race(List<? extends Callable<?>> actions) {
        usingWorkers { FixtureWorkers workers ->
            def start = new CyclicBarrier(actions.size())
            def tasks = actions.withIndex().collect { action, index ->
                workers.start("contender-${index + 1}".toString(), {
                    start.await(WATCHDOG.toNanos(), TimeUnit.NANOSECONDS)
                    return action.call()
                } as Callable)
            }
            tasks.collect { task -> result(task) }
        }
    }

    CountDownLatch releaseOnClose() {
        def latch = new CountDownLatch(1)
        releases.add(latch)
        latch
    }

    <Result> Future<Result> start(String name, Callable<Result> action) {
        def task = new FutureTask<Result>(action)
        def worker = Thread.ofPlatform().daemon().name(name).unstarted(task)
        workers.add(worker)
        worker.start()
        task
    }

    static <Result> Result result(Future<Result> task) {
        try {
            return task.get(WATCHDOG.toNanos(), TimeUnit.NANOSECONDS)
        } catch (ExecutionException failure) {
            throw new AssertionError('Worker failed', failure.cause)
        }
    }

    @Override
    void close() {
        releases.each { latch -> latch.countDown() }
        workers.each { worker -> worker.interrupt() }
        def survivors = []
        boolean interrupted = Thread.interrupted()
        try {
            workers.each { worker ->
                while (true) {
                    try {
                        if (!worker.join(WATCHDOG)) {
                            survivors.add(worker.name)
                        }
                        break
                    } catch (InterruptedException ignored) {
                        interrupted = true
                    }
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt()
            }
        }
        if (!survivors.isEmpty()) {
            throw new IllegalStateException("Workers did not stop: ${survivors}".toString())
        }
    }
}
