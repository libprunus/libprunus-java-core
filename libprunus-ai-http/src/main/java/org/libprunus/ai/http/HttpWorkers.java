package org.libprunus.ai.http;

import static java.util.concurrent.TimeUnit.NANOSECONDS;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadFactory;

final class HttpWorkers implements ThreadFactory {

    private final ThreadFactory factory =
            Thread.ofPlatform().daemon(true).name("prunus-http-", 0).factory();
    private final List<Thread> threads = new ArrayList<>();

    @Override
    public synchronized Thread newThread(Runnable action) {
        Thread worker = factory.newThread(action);
        threads.add(worker);
        return worker;
    }

    synchronized boolean stopped() {
        return threads.stream().noneMatch(Thread::isAlive);
    }

    void await(Duration timeout) throws InterruptedException {
        long budget = timeout.toNanos();
        long began = System.nanoTime();
        while (budget > System.nanoTime() - began) {
            List<Thread> snapshot;
            synchronized (this) {
                snapshot = List.copyOf(threads);
            }
            boolean joinedWorker = false;
            // Check executors before the reactor threads they may still start.
            for (int workerIndex = snapshot.size() - 1; workerIndex >= 0; workerIndex--) {
                Thread worker = snapshot.get(workerIndex);
                if (!worker.isAlive()) {
                    continue;
                }
                long remaining = budget - (System.nanoTime() - began);
                if (remaining <= 0) {
                    return;
                }
                // Liveness can become visible before the thread state leaves NEW.
                NANOSECONDS.timedJoin(worker, remaining);
                joinedWorker = true;
            }
            if (!joinedWorker || stopped()) {
                return;
            }
        }
    }
}
