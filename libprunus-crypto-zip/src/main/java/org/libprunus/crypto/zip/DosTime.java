package org.libprunus.crypto.zip;

import static org.libprunus.crypto.zip.ZipWriteRefusal.Operation.ADD;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** A zip entry time in the two 16-bit MS-DOS fields, at two-second resolution. */
record DosTime(int date, int time, long windowsTicks) {
    private static final int MINIMUM_YEAR = 1980;
    private static final int MAXIMUM_YEAR = 2107;
    private static final String OUT_OF_RANGE_MESSAGE =
            "A zip entry time must lie between " + MINIMUM_YEAR + " and " + MAXIMUM_YEAR;

    private static final int YEAR_SHIFT = 9;
    private static final int MONTH_SHIFT = 5;
    private static final int HOUR_SHIFT = 11;
    private static final int MINUTE_SHIFT = 5;

    static DosTime of(LocalDateTime moment) {
        int year = moment.getYear();
        if (year < MINIMUM_YEAR || year > MAXIMUM_YEAR) {
            throw ZipWriteRefusal.DOS_TIME.exception(ADD, OUT_OF_RANGE_MESSAGE);
        }
        int date = ((year - MINIMUM_YEAR) << YEAR_SHIFT)
                | (moment.getMonthValue() << MONTH_SHIFT)
                | moment.getDayOfMonth();
        int time = (moment.getHour() << HOUR_SHIFT) | (moment.getMinute() << MINUTE_SHIFT) | (moment.getSecond() >> 1);
        // NTFS extra fields represent UTC in 100 ns ticks from 1601, including odd seconds and fractions.
        long ticks = (moment.toEpochSecond(ZoneOffset.UTC) + 11_644_473_600L) * 10_000_000L + moment.getNano() / 100;
        return new DosTime(date, time, ticks);
    }

    static DosTime preserved(int packedDos, long windowsTicks) {
        return new DosTime(packedDos >>> Short.SIZE, Short.toUnsignedInt((short) packedDos), windowsTicks);
    }
}
