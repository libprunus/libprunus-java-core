package org.libprunus.ai.http.fixture

import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.http.fixture.TransportTestWait.withinBudget

import java.time.Duration
import java.time.Instant
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.Callable
import java.util.concurrent.Delayed
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

final class TransportTestScheduler extends AbstractExecutorService implements ScheduledExecutorService {
    static final Instant ORIGIN = Instant.parse('2026-01-02T03:04:05Z')

    private final Queue<Task<?>> pending = new PriorityQueue<>()
    private boolean stopped
    private final AtomicLong monotonic = new AtomicLong()
    private final AtomicReference<Instant> absolute = new AtomicReference<>(ORIGIN)

    long nanoTime() {
        monotonic.get()
    }

    Instant instant() {
        absolute.get()
    }

    void setUtc(Instant next) {
        absolute.set(next)
    }

    void advanceMonotonic(Duration elapsed) {
        monotonic.addAndGet(elapsed.toNanos())
    }

    void advance(Duration elapsed) {
        advanceMonotonic(elapsed)
        absolute.updateAndGet { it.plus(elapsed) }
        withinBudget('scheduled transport callbacks', {
            runReadyTasks()
            null
        } as Callable<Void>)
    }

    private void runReadyTasks() {
        Task<?> task = nextReady()
        while (task != null && !Thread.currentThread().isInterrupted()) {
            task.run()
            if (!task.isCancelled()) {
                await(task, 'scheduled transport callback')
            }
            task = nextReady()
        }
    }

    private synchronized Task<?> nextReady() {
        def next = pending.peek()
        next != null && next.getDelay(TimeUnit.NANOSECONDS) <= 0 ? pending.remove() : null
    }

    @Override
    void execute(Runnable task) {
        schedule(task, 0, TimeUnit.NANOSECONDS)
    }

    @Override
    ScheduledFuture<?> schedule(Runnable task, long delay, TimeUnit unit) {
        schedule({ task.run(); null } as Callable<Object>, delay, unit)
    }

    @Override
    synchronized <V> ScheduledFuture<V> schedule(Callable<V> task, long delay, TimeUnit unit) {
        if (stopped) {
            throw new RejectedExecutionException()
        }
        def scheduled = new Task<V>(task, nanoTime() + Math.max(0L, unit.toNanos(delay)), this)
        pending.add(scheduled)
        scheduled
    }

    @Override
    ScheduledFuture<?> scheduleAtFixedRate(Runnable task, long first, long period, TimeUnit unit) {
        throw new UnsupportedOperationException('TransportTestScheduler supports only one-shot scheduling')
    }

    @Override
    ScheduledFuture<?> scheduleWithFixedDelay(Runnable task, long first, long delay, TimeUnit unit) {
        throw new UnsupportedOperationException('TransportTestScheduler supports only one-shot scheduling')
    }

    @Override
    synchronized void shutdown() {
        shutdownNow()
    }

    @Override
    synchronized List<Runnable> shutdownNow() {
        stopped = true
        List<Runnable> outstanding = new ArrayList<>(pending)
        pending.clear()
        outstanding.each { it.cancel(false) }
        outstanding
    }

    @Override
    synchronized boolean isShutdown() {
        stopped
    }

    @Override
    synchronized boolean isTerminated() {
        stopped
    }

    @Override
    boolean awaitTermination(long time, TimeUnit unit) {
        isTerminated()
    }

    private static final class Task<V> extends FutureTask<V> implements ScheduledFuture<V> {
        final long due
        private final TransportTestScheduler clock

        Task(Callable<V> action, long due, TransportTestScheduler clock) {
            super(action)
            this.due = due
            this.clock = clock
        }

        @Override
        long getDelay(TimeUnit unit) {
            unit.convert(due - clock.nanoTime(), TimeUnit.NANOSECONDS)
        }

        @Override
        int compareTo(Delayed other) {
            Long.compare(due - ((Task<?>) other).due, 0L)
        }
    }
}
