package org.libprunus.ai.clock;

public interface CancellationSignal {

    boolean cancelled();

    CancellationRegistration onCancel(Runnable action);

    static CancellationSignal none() {
        return NeverCancelled.INSTANCE;
    }
}
