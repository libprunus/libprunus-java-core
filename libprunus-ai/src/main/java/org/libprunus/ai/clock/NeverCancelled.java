package org.libprunus.ai.clock;

import static org.libprunus.ai.construction.Validation.DEFAULT;

import org.libprunus.ai.construction.BuilderLifecycle;

final class NeverCancelled implements CancellationSignal {

    static final CancellationSignal INSTANCE = new NeverCancelled();

    private static final CancellationRegistration REGISTRATION = () -> {};

    private NeverCancelled() {}

    @Override
    public boolean cancelled() {
        return false;
    }

    @Override
    public CancellationRegistration onCancel(Runnable action) {
        BuilderLifecycle.require(action, "cancellation action", DEFAULT);
        return REGISTRATION;
    }
}
