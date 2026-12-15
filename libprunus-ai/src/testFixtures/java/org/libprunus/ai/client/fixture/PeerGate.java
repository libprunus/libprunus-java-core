package org.libprunus.ai.client.fixture;

import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;

/** One gate may serve several exchanges; the peer that served it opens it on close. */
public final class PeerGate {
    public enum State {
        /** Closed; no exchange has arrived. */
        WAITING,
        /** Closed; at least one exchange is parked. */
        REACHED,
        OPEN
    }

    /** How a parked exchange left the gate. */
    enum Parking {
        OPENED,
        TIMED_OUT,
        INTERRUPTED
    }

    private enum Transition {
        ARRIVE,
        RELEASE
    }

    private final AtomicReference<State> state = new AtomicReference<>(State.WAITING);
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();

    public State state() {
        return state.get();
    }

    /** Idempotent; releases every parked exchange. */
    public void open() {
        transition(Transition.RELEASE);
    }

    /** Returns once an exchange has reached the gate or the gate is open. Bounded by {@link ClientWindow#WAIT}. */
    public void awaitReached() {
        try {
            if (!awaitState(current -> current != State.WAITING)) {
                throw new AssertionError("Timed out waiting for the exchange to reach the gate");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while waiting for the exchange to reach the gate", interrupted);
        }
    }

    /** Parks the calling exchange until the gate is open; an already open gate returns at once. */
    Parking park() {
        transition(Transition.ARRIVE);
        try {
            return awaitState(current -> current == State.OPEN) ? Parking.OPENED : Parking.TIMED_OUT;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Parking.INTERRUPTED;
        }
    }

    private void transition(Transition transition) {
        lock.lock();
        try {
            state.updateAndGet(current -> switch (transition) {
                case ARRIVE -> current == State.WAITING ? State.REACHED : current;
                case RELEASE -> State.OPEN;
            });
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    private boolean awaitState(Predicate<State> wanted) throws InterruptedException {
        long remaining = ClientWindow.WAIT.toNanos();
        lock.lockInterruptibly();
        try {
            while (!wanted.test(state.get())) {
                if (remaining <= 0) {
                    return false;
                }
                remaining = changed.awaitNanos(remaining);
            }
            return true;
        } finally {
            lock.unlock();
        }
    }
}
