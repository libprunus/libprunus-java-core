package org.libprunus.ai.admission.fixture

import org.libprunus.ai.clock.CancellationRegistration
import org.libprunus.ai.clock.CancellationSignal

final class TestCancellationSignal implements CancellationSignal {
    private final Set<Runnable> actions = new LinkedHashSet<>()
    private boolean cancelled
    Runnable beforeCheck = {} as Runnable

    @Override
    boolean cancelled() {
        beforeCheck.run()
        cancelled
    }

    @Override
    CancellationRegistration onCancel(Runnable action) {
        if (cancelled) {
            action.run()
        } else {
            actions.add(action)
        }
        return { actions.remove(action) } as CancellationRegistration
    }

    void cancel() {
        if (cancelled) {
            return
        }
        cancelled = true
        def registered = List.copyOf(actions)
        actions.clear()
        registered.each { action -> action.run() }
    }
}
