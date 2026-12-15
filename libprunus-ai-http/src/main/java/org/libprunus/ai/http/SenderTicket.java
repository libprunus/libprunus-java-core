package org.libprunus.ai.http;

import static java.util.concurrent.TimeUnit.NANOSECONDS;

import java.time.Duration;
import java.util.concurrent.Future;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.admission.CallReservation;
import org.libprunus.ai.clock.CancellationRegistration;
import org.libprunus.ai.protocol.TransportExchange.NotStartedReason;
import org.libprunus.ai.protocol.TransportSubmission;
import org.libprunus.ai.protocol.TransportSubmission.OriginalAttempt;

final class SenderTicket implements TransportSubmission.Ticket {

    enum TicketState {
        ISSUED,
        EXPIRED,
        CANCELLED,
        SUBMITTING,
        SPENT
    }

    final ExchangeSender owner;
    final OriginalAttempt original;
    final SubmissionWindow window;
    final CallReservation capacity;
    TicketState state = TicketState.ISSUED;

    @Nullable
    NotStartedReason expiryReason;

    private @Nullable Future<?> expiry;
    private @Nullable CancellationRegistration cancelRegistration;

    SenderTicket(ExchangeSender owner, OriginalAttempt original, SubmissionWindow window, CallReservation capacity) {
        this.owner = owner;
        this.original = original;
        this.window = window;
        this.capacity = capacity;
    }

    void arm() {
        var remaining = window.remaining();
        Duration delay = remaining
                .start()
                .map(start -> SubmissionWindow.smaller(start, remaining.total()))
                .orElse(remaining.total());
        expiry = owner.configuration()
                .scheduler()
                .schedule(() -> owner.expire(this), SubmissionWindow.nanos(delay), NANOSECONDS);
    }

    void watchCancellation() {
        var registered = original.cancellation().onCancel(() -> owner.abandon(this, TicketState.CANCELLED));
        if (state == TicketState.ISSUED) {
            cancelRegistration = registered;
        } else {
            registered.close();
        }
    }

    void disarm() {
        var pending = expiry;
        if (pending != null) {
            pending.cancel(false);
            expiry = null;
        }
        var registered = cancelRegistration;
        if (registered != null) {
            cancelRegistration = null;
            registered.close();
        }
    }

    @Override
    public void close() {
        owner.abandon(this, TicketState.SPENT);
    }
}
