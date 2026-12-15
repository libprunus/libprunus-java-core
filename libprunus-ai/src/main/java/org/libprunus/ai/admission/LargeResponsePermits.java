package org.libprunus.ai.admission;

import org.libprunus.ai.clock.CallWindow;
import org.libprunus.ai.clock.CancellationSignal;

public interface LargeResponsePermits {

    long thresholdBytes();

    /** Waits within the original window and leaves the queue on cancellation or interruption. */
    PermitResult acquire(CallWindow window, CancellationSignal cancellation);
}
