package org.libprunus.core.time;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;

public final class ZonedMoments {
    private ZonedMoments() {}

    public static OffsetDateTime now(Clock clock, ZoneId zone) {
        return convert(clock.instant(), zone);
    }

    public static OffsetDateTime convert(Instant instant, ZoneId zone) {
        return OffsetDateTime.ofInstant(instant, zone);
    }
}
