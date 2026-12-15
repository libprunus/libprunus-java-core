package org.libprunus.ai.client;

import java.util.Collection;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.admission.LargeResponsePermits;
import org.libprunus.ai.admission.PermitResult;
import org.libprunus.ai.catalog.ModelRegistration;
import org.libprunus.ai.clock.CallWindow;
import org.libprunus.ai.clock.CancellationSignal;
import org.libprunus.ai.protocol.ProtocolProvider.ConfigurationRefusal;

final class ResponsePool implements LargeResponsePermits {
    private static final long DEFAULT_THRESHOLD = 64 * 1024;
    private static @Nullable LargeResponsePermits active;
    private static int clients;
    private final long threshold;
    private final int capacity;
    private final Semaphore slots;

    private ResponsePool(long threshold, int capacity) {
        this.threshold = threshold;
        this.capacity = capacity;
        slots = new Semaphore(capacity, true);
    }

    static synchronized LargeResponsePermits acquireForClient(
            Collection<ModelRegistration> models,
            @Nullable LargeResponsePermits supplied,
            long requested,
            int capacity) {
        long maximum = models.stream()
                .flatMap(model -> model.routes().values().stream())
                .map(route -> route.transport().reception())
                .mapToLong(profile -> Math.max(profile.wireBytes(), profile.decodedBytes()))
                .max()
                .orElseThrow();
        long threshold = supplied != null
                ? supplied.thresholdBytes()
                : requested == 0 ? Math.min(DEFAULT_THRESHOLD, maximum) : requested;
        if (threshold <= 0 || threshold > maximum || capacity < 1) {
            throw new ConfigurationRefusal(ConfigurationRefusal.Reason.RESPONSE_LIMITS);
        }
        if (active == null) {
            active = supplied != null ? supplied : new ResponsePool(threshold, capacity);
        } else if (supplied != null
                ? active != supplied
                : !(active instanceof ResponsePool pool && pool.threshold == threshold && pool.capacity == capacity)) {
            throw new ConfigurationRefusal(ConfigurationRefusal.Reason.CONFLICTING_POOL);
        }
        clients++;
        return active;
    }

    static synchronized void releaseClient() {
        if (--clients == 0) {
            active = null;
        }
    }

    @Override
    public long thresholdBytes() {
        return threshold;
    }

    @Override
    public PermitResult acquire(CallWindow window, CancellationSignal cancellation) {
        Thread waiter = Thread.currentThread();
        try (var _ = cancellation.onCancel(waiter::interrupt)) {
            if (cancellation.cancelled()) {
                return new PermitResult.Cancelled();
            }
            if (!slots.tryAcquire(window.remaining().total().toNanos(), TimeUnit.NANOSECONDS)) {
                return new PermitResult.WindowClosed();
            }
            if (cancellation.cancelled() || window.remaining().total().isZero()) {
                slots.release();
                return cancellation.cancelled() ? new PermitResult.Cancelled() : new PermitResult.WindowClosed();
            }
            var held = new AtomicBoolean(true);
            return new PermitResult.Acquired(() -> {
                if (held.compareAndSet(true, false)) {
                    slots.release();
                }
            });
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new PermitResult.Cancelled();
        }
    }
}
