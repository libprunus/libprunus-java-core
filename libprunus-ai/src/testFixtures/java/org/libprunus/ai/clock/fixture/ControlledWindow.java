package org.libprunus.ai.clock.fixture;

import java.time.Duration;
import java.util.function.LongSupplier;
import org.libprunus.ai.clock.CallWindow;

public final class ControlledWindow {

    private ControlledWindow() {}

    public static CallWindow starting(Duration total, LongSupplier monotonicNanoseconds) {
        long totalNanoseconds = total.toNanos();
        long startedAt = monotonicNanoseconds.getAsLong();
        return CallWindow.following(() -> {
            long elapsed = monotonicNanoseconds.getAsLong() - startedAt;
            long remaining = elapsed < 0 || elapsed >= totalNanoseconds ? 0 : totalNanoseconds - elapsed;
            return CallWindow.Remaining.builder()
                    .total(Duration.ofNanos(remaining))
                    .build();
        });
    }
}
