package org.libprunus.core.log.runtime;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.libprunus.core.log.LogRenderingPolicy;

/** A fresh JVM isolates the once-only log binding from other tests. */
public final class LogRuntimeConcurrentInitProbe {

    private LogRuntimeConcurrentInitProbe() {
        throw new UnsupportedOperationException();
    }

    public static void main(String[] args) throws InterruptedException {
        int threadCount = 16;
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threadCount);
        AtomicInteger winners = new AtomicInteger();
        AtomicInteger alreadyInitializedCount = new AtomicInteger();
        AtomicInteger otherThrowables = new AtomicInteger();

        AbstractLogConfig probeBinding = new AbstractLogConfig() {
            @Override
            public int getMaxMessageLength() {
                return 4096;
            }

            @Override
            public boolean isWhitelisted(Class<?> type) {
                return type == Integer.class;
            }
        };

        Thread[] threads = new Thread[threadCount];
        for (int i = 0; i < threadCount; i++) {
            threads[i] = new Thread(
                    () -> {
                        try {
                            startLatch.await();
                            try {
                                LogRuntime.initializeBinding(probeBinding);
                                winners.incrementAndGet();
                            } catch (IllegalStateException failure) {
                                if ("LogRuntime binding has already been initialized".equals(failure.getMessage())) {
                                    alreadyInitializedCount.incrementAndGet();
                                } else {
                                    otherThrowables.incrementAndGet();
                                }
                            } catch (Throwable _) {
                                otherThrowables.incrementAndGet();
                            }
                        } catch (InterruptedException _) {
                            Thread.currentThread().interrupt();
                            otherThrowables.incrementAndGet();
                        } finally {
                            doneLatch.countDown();
                        }
                    },
                    "init-racer-" + i);
            threads[i].start();
        }

        startLatch.countDown();
        doneLatch.await();

        System.out.println("WINNERS=" + winners.get());
        System.out.println("ALREADY_INITIALIZED_COUNT=" + alreadyInitializedCount.get());
        System.out.println("OTHER_THROWABLES=" + otherThrowables.get());
        System.out.println("BINDING_MAX_LENGTH=" + LogRuntime.getGlobalMaxMessageLength());
        System.out.println("BINDING_MAX_LENGTH_IS_DEFAULT="
                + (LogRuntime.getGlobalMaxMessageLength() == LogRenderingPolicy.DEFAULT_MESSAGE_LENGTH));
    }
}
