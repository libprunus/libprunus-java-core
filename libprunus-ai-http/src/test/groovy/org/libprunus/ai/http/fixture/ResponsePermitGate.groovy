package org.libprunus.ai.http.fixture

import static org.libprunus.ai.http.fixture.TransportTestWait.await

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import org.libprunus.ai.admission.LargeResponsePermit
import org.libprunus.ai.admission.PermitResult
import org.libprunus.ai.clock.CallWindow
import org.libprunus.ai.clock.CancellationSignal

final class ResponsePermitGate {
    final CompletableFuture<Attempt> entered = new CompletableFuture<>()
    final CompletableFuture<PermitResult> decision = new CompletableFuture<>()
    final CountDownLatch interrupted = new CountDownLatch(1)

    PermitResult acquire(CallWindow window, CancellationSignal cancellation,
                         PermitResult onInterrupt = new PermitResult.Cancelled()) {
        entered.complete(new Attempt(Thread.currentThread(), window, cancellation, window.remaining().total()))
        try {
            await(decision, 'response permit decision')
        } catch (InterruptedException ignored) {
            interrupted.countDown()
            onInterrupt
        }
    }

    void grant(LargeResponsePermit permit) {
        decision.complete(new PermitResult.Acquired(permit))
    }

    void cancel() {
        decision.complete(new PermitResult.Cancelled())
    }

    record Attempt(Thread thread, CallWindow window, CancellationSignal cancellation, Duration remaining) {}
}
