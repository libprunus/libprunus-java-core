package org.libprunus.ai.admission;

import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.core.annotation.NotApi;

public final class SendCapacityPool {

    private final int capacity;
    private int occupied;
    private int waiters;

    private SendCapacityPool(int capacity) {
        this.capacity = capacity;
    }

    public static SendCapacityPool create(int capacity) {
        DEFAULT.requirePositive(capacity, "capacity");
        return new SendCapacityPool(capacity);
    }

    @NotApi
    public Optional<CallReservation> tryReserve() {
        return Optional.ofNullable(tryAcquire());
    }

    @NotApi
    public synchronized Optional<CallReservation> awaitReservation(LongSupplier remainingNanos)
            throws InterruptedException {
        waiters++;
        boolean reserved = false;
        try {
            for (long remaining = remainingNanos.getAsLong(); remaining > 0; remaining = remainingNanos.getAsLong()) {
                var ticket = tryAcquire();
                if (ticket != null) {
                    reserved = true;
                    return Optional.of(ticket);
                }
                TimeUnit.NANOSECONDS.timedWait(this, remaining);
            }
            return Optional.empty();
        } finally {
            waiters--;
            if (!reserved && occupied < capacity) {
                signalOneWaiter();
            }
        }
    }

    @NotApi
    public synchronized void wakeWaiters() {
        if (waiters > 0) {
            notifyAll();
        }
    }

    private void signalOneWaiter() {
        if (waiters > 0) {
            notify();
        }
    }

    synchronized @Nullable Ticket tryAcquire() {
        if (occupied == capacity) {
            return null;
        }
        Ticket ticket = new Ticket();
        occupied++;
        return ticket;
    }

    private synchronized void close(Ticket ticket) {
        if (ticket.state == Outstanding.INSTANCE) {
            complete(ticket, ReservationOutcome.NOT_HANDED_OFF);
        }
    }

    private void complete(Ticket ticket, ReservationOutcome outcome) {
        ticket.state = new Finished(outcome);
        occupied--;
        signalOneWaiter();
    }

    private synchronized void finish(Ticket ticket, ReservationOutcome outcome) {
        BuilderLifecycle.require(outcome, "reservation outcome", DEFAULT, "Reservation outcome is required");
        switch (ticket.state) {
            case Outstanding _ -> complete(ticket, outcome);
            case Finished finished -> {
                if (finished.outcome() != outcome) {
                    throw RuleRefusal.refused(
                            RefusalRule.CONSTRAINT,
                            "reservation outcome",
                            new IllegalStateException("Reservation already finished with a different outcome"));
                }
            }
        }
    }

    private sealed interface TicketState permits Outstanding, Finished {}

    private enum Outstanding implements TicketState {
        INSTANCE
    }

    private record Finished(ReservationOutcome outcome) implements TicketState {}

    final class Ticket implements CallReservation {

        private TicketState state = Outstanding.INSTANCE;

        private Ticket() {}

        @Override
        public void close() {
            SendCapacityPool.this.close(this);
        }

        @Override
        public void finish(ReservationOutcome outcome) {
            SendCapacityPool.this.finish(this, outcome);
        }
    }
}
