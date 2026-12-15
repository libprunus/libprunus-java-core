package org.libprunus.ai.http;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Optional;
import java.util.function.LongSupplier;
import org.libprunus.ai.clock.CallWindow;
import org.libprunus.ai.protocol.TransportExchange.NotStartedReason;
import org.libprunus.ai.protocol.TransportSubmission.OriginalAttempt;

final class SubmissionWindow {

    private final OriginalAttempt original;
    private final InstantSource utc;
    private final LongSupplier monotonicTime;
    private final Optional<AbsoluteSample> initial;

    SubmissionWindow(OriginalAttempt original, InstantSource utc, LongSupplier monotonicTime) {
        this.original = original;
        this.utc = utc;
        this.monotonicTime = monotonicTime;
        initial = original.notAfter().map(this::sample);
    }

    CallWindow.Remaining remaining() {
        if (initial.isEmpty()) {
            return original.window().remaining();
        }
        AbsoluteSample current = sample(original.notAfter().orElseThrow());
        var remaining = original.window().remaining();
        long now = monotonicTime.getAsLong();
        Duration start = smaller(current.remaining(now), initial.get().remaining(now));
        if (remaining.start().isPresent()) {
            start = smaller(start, remaining.start().get());
        }
        return CallWindow.Remaining.builder()
                .total(remaining.total())
                .start(Duration.ofNanos(nanos(start)))
                .build();
    }

    Optional<NotStartedReason> clockStop() {
        var remaining = remaining();
        if (remaining.start().filter(Duration::isZero).isPresent()) {
            return Optional.of(NotStartedReason.START_WINDOW_CLOSED);
        }
        return remaining.total().isZero() ? Optional.of(NotStartedReason.TOTAL_WINDOW_CLOSED) : Optional.empty();
    }

    private AbsoluteSample sample(Instant deadline) {
        long before = monotonicTime.getAsLong();
        Duration remaining = Duration.between(utc.instant(), deadline);
        if (remaining.isNegative()) {
            remaining = Duration.ZERO;
        }
        return new AbsoluteSample(before, remaining);
    }

    static Duration smaller(Duration first, Duration second) {
        return first.compareTo(second) <= 0 ? first : second;
    }

    static long nanos(Duration time) {
        try {
            return time.toNanos();
        } catch (ArithmeticException failure) {
            return Long.MAX_VALUE;
        }
    }

    private record AbsoluteSample(long before, Duration remaining) {

        Duration remaining(long now) {
            long elapsed = now - before;
            if (elapsed < 0 || remaining.compareTo(Duration.ofNanos(elapsed)) <= 0) {
                return Duration.ZERO;
            }
            return remaining.minusNanos(elapsed);
        }
    }
}
