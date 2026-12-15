package org.libprunus.ai.clock.fixture

import java.time.Duration

final class DurationBoundaries {
    static final Duration NEGATIVE_NANOSECOND = Duration.ofNanos(-1)
    static final Duration MAXIMUM_NANOSECOND_DURATION = Duration.ofNanos(Long.MAX_VALUE)
    static final Duration FIRST_OVERFLOWING_DURATION = MAXIMUM_NANOSECOND_DURATION.plusNanos(1)

    private DurationBoundaries() {
    }

}
