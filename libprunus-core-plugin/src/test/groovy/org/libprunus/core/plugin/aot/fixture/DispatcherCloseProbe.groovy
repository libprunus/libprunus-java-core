package org.libprunus.core.plugin.aot.fixture

import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import net.bytebuddy.build.Plugin
import net.bytebuddy.description.type.TypeDescription
import net.bytebuddy.dynamic.ClassFileLocator
import net.bytebuddy.dynamic.DynamicType

final class DispatcherCloseProbe implements Plugin {

    private static final Duration CLOSE_WAIT = Duration.ofSeconds(5)

    private final CountDownLatch cleanupRunning = new CountDownLatch(1)
    private final CountDownLatch cleanupMayFinish = new CountDownLatch(1)
    private final AtomicReference<Throwable> failure = new AtomicReference<>()
    private Thread closeThread

    void start(Runnable closeDispatcher) {
        closeThread = new Thread(closeDispatcher, "dispatcher-close-probe")
        closeThread.setDaemon(true)
        closeThread.setUncaughtExceptionHandler({ Thread worker, Throwable cause ->
            failure.set(cause)
        } as Thread.UncaughtExceptionHandler)
        closeThread.start()
        assert cleanupRunning.await(CLOSE_WAIT.toMillis(), TimeUnit.MILLISECONDS): "Timed out waiting for plugin cleanup to begin"
    }

    void finish() {
        cleanupMayFinish.countDown()
        if (closeThread != null) {
            assert closeThread.join(CLOSE_WAIT): "Timed out waiting for dispatcher close to finish"
            assert failure.get() == null: "Dispatcher close failed"
        }
    }

    @Override
    boolean matches(TypeDescription target) { true }

    @Override
    DynamicType.Builder<?> apply(
            DynamicType.Builder<?> builder,
            TypeDescription typeDescription,
            ClassFileLocator classFileLocator) {
        throw new AssertionError("Dispatcher applied a plugin while closing")
    }

    @Override
    void close() {
        cleanupRunning.countDown()
        assert cleanupMayFinish.await(CLOSE_WAIT.toMillis(), TimeUnit.MILLISECONDS): "Timed out waiting to release plugin cleanup"
    }
}
