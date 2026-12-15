package org.libprunus.ai.admission;

import static org.libprunus.ai.construction.Validation.Agreement.PLURAL;
import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.clock.CallWindow;
import org.libprunus.ai.clock.CancellationSignal;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;

public final class HostCallAdmission implements CallAdmission {

    private final SendCapacityPool capacity;

    private final InstantSource wallTime;

    private HostCallAdmission(SendCapacityPool capacity, InstantSource wallTime) {
        this.capacity = capacity;
        this.wallTime = wallTime;
    }

    public static HostCallAdmission create(SendCapacityPool capacity) {
        return create(capacity, InstantSource.system());
    }

    static HostCallAdmission create(SendCapacityPool capacity, InstantSource wallTime) {
        return new HostCallAdmission(
                BuilderLifecycle.require(capacity, "capacity pool", DEFAULT),
                BuilderLifecycle.require(wallTime, "wall time source", DEFAULT));
    }

    @Override
    public AdmissionDecision acquire(AdmissionRequest request, CallWindow window, CancellationSignal cancellation) {
        String subject = "request, window and cancellation signal";
        BuilderLifecycle.require(request != null && window != null && cancellation != null, subject, DEFAULT, PLURAL);
        RefusalRule refusal = admissionRefusal(cancellation, request, window);
        if (refusal != null) {
            return denied(refusal);
        }
        SendCapacityPool.Ticket ticket = capacity.tryAcquire();
        if (ticket == null) {
            return denied(RefusalRule.CAPACITY);
        }
        boolean granted = false;
        try {
            refusal = admissionRefusal(cancellation, request, window);
            if (refusal != null) {
                return denied(refusal);
            }
            AdmissionDecision decision = new AdmissionDecision.Granted(ticket);
            granted = true;
            return decision;
        } finally {
            if (!granted) {
                ticket.close();
            }
        }
    }

    private static AdmissionDecision denied(RefusalRule rule) {
        return RuleRefusal.refused(rule, "admission", new AdmissionDecision.Denied());
    }

    private @Nullable RefusalRule admissionRefusal(
            CancellationSignal cancellation, AdmissionRequest request, CallWindow window) {
        if (cancellation.cancelled()) {
            return RefusalRule.CANCELLATION;
        }
        return withinWindow(request, window) ? null : RefusalRule.WINDOW;
    }

    private boolean withinWindow(AdmissionRequest request, CallWindow window) {
        CallWindow.Remaining remaining = window.remaining();
        Optional<Duration> start = remaining.start();
        Optional<Instant> deadline = request.notAfter();
        return (start.isEmpty() || !start.get().isZero())
                && !remaining.total().isZero()
                && (deadline.isEmpty() || wallTime.instant().isBefore(deadline.get()));
    }
}
