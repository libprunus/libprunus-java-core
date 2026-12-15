package org.libprunus.ai.clock;

import static org.libprunus.ai.construction.ConstructionBounds.PROFILE;
import static org.libprunus.ai.construction.ConstructionBounds.requireBounds;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.LinkedHashSet;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.ConstructionBounds;

public final class CancellationSource {

    private final SourceSignal signal;

    private CancellationSource(ConstructionBounds bounds) {
        signal = new SourceSignal(bounds.cancellationRegistrations());
    }

    public static CancellationSource create() {
        return create(PROFILE);
    }

    public static CancellationSource create(ConstructionBounds bounds) {
        return new CancellationSource(requireBounds(bounds));
    }

    public CancellationSignal signal() {
        return signal;
    }

    public void cancel() {
        signal.cancel();
    }

    private static final class SourceSignal implements CancellationSignal {

        private final int maximumRegistrations;
        private @Nullable Set<Registration> pending = new LinkedHashSet<>();
        private volatile boolean cancelled;

        private SourceSignal(int maximumRegistrations) {
            this.maximumRegistrations = maximumRegistrations;
        }

        @Override
        public boolean cancelled() {
            return cancelled;
        }

        @Override
        public CancellationRegistration onCancel(Runnable action) {
            BuilderLifecycle.require(action, "cancellation action", DEFAULT);
            synchronized (this) {
                if (pending != null) {
                    ConstructionBounds.requireItemCount(
                            pending.size() + 1,
                            "cancellation registrations",
                            maximumRegistrations,
                            ConstructionBounds.ITEM_COUNT);
                    Registration registration = new Registration(this, action);
                    pending.add(registration);
                    return registration;
                }
            }
            action.run();
            return CancellationSignal.none().onCancel(action);
        }

        private void cancel() {
            Set<Registration> registered;
            synchronized (this) {
                if (pending == null) {
                    return;
                }
                registered = pending;
                pending = null;
                cancelled = true;
            }
            Throwable first = null;
            for (Registration registration : registered) {
                Runnable action = registration.take();
                if (action != null) {
                    try {
                        action.run();
                    } catch (RuntimeException | Error failure) {
                        if (first == null) {
                            first = failure;
                        } else if (failure != first) {
                            first.addSuppressed(failure);
                        }
                    }
                }
            }
            if (first instanceof RuntimeException failure) {
                throw failure;
            }
            if (first instanceof Error failure) {
                throw failure;
            }
        }
    }

    private static final class Registration implements CancellationRegistration {

        private final SourceSignal owner;
        private @Nullable Runnable action;

        private Registration(SourceSignal owner, Runnable action) {
            this.owner = owner;
            this.action = action;
        }

        private @Nullable Runnable take() {
            synchronized (owner) {
                Runnable selected = action;
                action = null;
                return selected;
            }
        }

        @Override
        public void close() {
            synchronized (owner) {
                action = null;
                if (owner.pending != null) {
                    owner.pending.remove(this);
                }
            }
        }
    }
}
