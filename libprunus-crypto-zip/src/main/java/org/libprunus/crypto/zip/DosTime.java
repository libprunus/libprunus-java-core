package org.libprunus.crypto.zip;

import java.time.LocalDateTime;

/** A zip entry time in the two 16-bit MS-DOS fields, at two-second resolution. */
record DosTime(int date, int time) {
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
            throw new IllegalArgumentException(OUT_OF_RANGE_MESSAGE);
        }
        int date = ((year - MINIMUM_YEAR) << YEAR_SHIFT)
                | (moment.getMonthValue() << MONTH_SHIFT)
                | moment.getDayOfMonth();
        int time = (moment.getHour() << HOUR_SHIFT) | (moment.getMinute() << MINUTE_SHIFT) | (moment.getSecond() >> 1);
        return new DosTime(date, time);
    }
}
