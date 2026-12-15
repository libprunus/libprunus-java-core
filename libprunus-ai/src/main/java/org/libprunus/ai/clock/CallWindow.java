package org.libprunus.ai.clock;

import static org.libprunus.ai.construction.Validation.DEFAULT;

import java.time.Duration;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.construction.BuilderLifecycle;
import org.libprunus.ai.construction.diagnostic.DurationBounds;
import org.libprunus.ai.construction.diagnostic.DurationBounds.DurationDiagnostic;
import org.libprunus.ai.construction.diagnostic.DurationBounds.DurationMinimum;

public final class CallWindow {

    private static final DurationDiagnostic WINDOW_DURATION = DurationDiagnostic.forField("Duration");

    private final Supplier<Remaining> remainingSupplier;

    private CallWindow(Supplier<Remaining> remainingSupplier) {
        this.remainingSupplier =
                BuilderLifecycle.require(remainingSupplier, "window supplier", DEFAULT, "Window supplier is required");
    }

    public static CallWindow starting(Duration total) {
        long totalNanoseconds = DurationBounds.requireDurationInNanos(
                        total, "total duration", DurationMinimum.NONNEGATIVE, WINDOW_DURATION)
                .toNanos();
        long startedAt = System.nanoTime();
        return new CallWindow(() -> new Remaining(
                Duration.ofNanos(remainingNanoseconds(totalNanoseconds, System.nanoTime() - startedAt)),
                Optional.empty()));
    }

    private static long remainingNanoseconds(long totalNanoseconds, long elapsedNanoseconds) {
        return elapsedNanoseconds < 0 || elapsedNanoseconds >= totalNanoseconds
                ? 0
                : totalNanoseconds - elapsedNanoseconds;
    }

    public static CallWindow following(Supplier<Remaining> remaining) {
        return new CallWindow(remaining);
    }

    public Remaining remaining() {
        @Nullable Remaining snapshot = remainingSupplier.get();
        return BuilderLifecycle.require(
                snapshot, "window snapshot", DEFAULT, "The window supplier returned no snapshot");
    }

    public static final class Remaining {

        private final Duration total;
        private final Optional<Duration> start;

        private Remaining(Duration total, Optional<Duration> start) {
            this.total = total;
            this.start = start;
        }

        public static Builder builder() {
            return new Builder();
        }

        public Duration total() {
            return total;
        }

        public Optional<Duration> start() {
            return start;
        }

        public static final class Builder {

            private final BuilderLifecycle lifecycle = new BuilderLifecycle();
            private @Nullable Duration total;
            private Optional<Duration> start = Optional.empty();

            private Builder() {}

            public Builder total(Duration value) {
                total = DurationBounds.requireDurationInNanos(
                        value, "total duration", DurationMinimum.NONNEGATIVE, WINDOW_DURATION);
                return this;
            }

            public Builder start(Duration value) {
                start = Optional.of(DurationBounds.requireDurationInNanos(
                        value, "start duration", DurationMinimum.NONNEGATIVE, WINDOW_DURATION));
                return this;
            }

            public Remaining build() {
                lifecycle.consume(DEFAULT, "call window");
                return new Remaining(
                        BuilderLifecycle.require(total, "total duration", DEFAULT, "Total duration is required"),
                        start);
            }
        }
    }
}
