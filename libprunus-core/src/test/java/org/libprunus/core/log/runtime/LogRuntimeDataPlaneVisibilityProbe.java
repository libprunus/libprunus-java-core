package org.libprunus.core.log.runtime;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** A writer flips the linked config while a reader polls {@link LogRuntime#isEnabled}; prints OBSERVED_* flags. */
public final class LogRuntimeDataPlaneVisibilityProbe {

    private LogRuntimeDataPlaneVisibilityProbe() {
        throw new UnsupportedOperationException();
    }

    public static void main(String[] args) throws InterruptedException {
        AtomicReference<LogRuntimeConfig> activeRef = new AtomicReference<>(new LogRuntimeConfig(true));
        LogRuntime.linkToDataPlane(activeRef::get);

        int flipCount = 8192;
        CountDownLatch readerReady = new CountDownLatch(1);
        AtomicBoolean writerDone = new AtomicBoolean(false);
        AtomicBoolean observedTrue = new AtomicBoolean(false);
        AtomicBoolean observedFalse = new AtomicBoolean(false);
        AtomicBoolean observedNullPointer = new AtomicBoolean(false);
        AtomicBoolean observedOther = new AtomicBoolean(false);

        Thread reader = new Thread(
                () -> {
                    readerReady.countDown();
                    while (!writerDone.get()) {
                        try {
                            if (LogRuntime.isEnabled()) {
                                observedTrue.set(true);
                            } else {
                                observedFalse.set(true);
                            }
                        } catch (NullPointerException _) {
                            observedNullPointer.set(true);
                        } catch (Throwable _) {
                            observedOther.set(true);
                        }
                    }
                },
                "data-plane-reader");
        reader.setDaemon(true);
        reader.start();

        readerReady.await();
        int i = 0;
        while (i < flipCount || !observedTrue.get() || !observedFalse.get()) {
            activeRef.set(new LogRuntimeConfig(i % 2 == 0));
            i++;
        }
        writerDone.set(true);
        reader.join();

        System.out.println("OBSERVED_ENABLED_TRUE=" + observedTrue.get());
        System.out.println("OBSERVED_ENABLED_FALSE=" + observedFalse.get());
        System.out.println("OBSERVED_NULL_POINTER=" + observedNullPointer.get());
        System.out.println("OBSERVED_OTHER_THROWABLE=" + observedOther.get());
    }
}
