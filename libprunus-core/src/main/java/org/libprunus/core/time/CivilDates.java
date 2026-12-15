package org.libprunus.core.time;

import java.time.DateTimeException;
import java.time.LocalDate;

public final class CivilDates {
    private static final long MONTHS_PER_CYCLE = 400L * 12;
    private static final long DAYS_PER_CYCLE = 146097;

    private CivilDates() {}

    /** Clamps at month end before shifting days. Only the final year has to fit. */
    public static LocalDate add(LocalDate date, long months, long days) {
        // Whole Gregorian cycles can cancel against days even outside LocalDate's range.
        long cycles = months / MONTHS_PER_CYCLE;
        LocalDate partial = date.plusMonths(months % MONTHS_PER_CYCLE);
        try {
            long elapsed = Math.addExact(cycles, days / DAYS_PER_CYCLE);
            long adjustment = Math.addExact(Math.multiplyExact(elapsed, DAYS_PER_CYCLE), days % DAYS_PER_CYCLE);
            LocalDate result = LocalDate.ofEpochDay(Math.addExact(partial.toEpochDay(), adjustment));
            requireYear(result.getYear());
            return result;
        } catch (ArithmeticException overflow) {
            throw new DateTimeException("Date outside the supported years");
        }
    }

    public static long daysBetween(LocalDate first, LocalDate second) {
        return second.toEpochDay() - first.toEpochDay();
    }

    public static int weekday(LocalDate date) {
        return date.getDayOfWeek().getValue();
    }

    static void requireYear(int year) {
        if (year < 1 || year > 9999) {
            throw new DateTimeException("Date outside the supported years");
        }
    }
}
