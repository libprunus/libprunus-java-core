package org.libprunus.ai.outcome;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Month;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

final class HttpDate {

    private static final String[] SHORT_WEEKDAYS = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};
    private static final String[] LONG_WEEKDAYS = {
        "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"
    };
    private static final Map<String, Month> MONTHS = Map.ofEntries(
            Map.entry("Jan", Month.JANUARY),
            Map.entry("Feb", Month.FEBRUARY),
            Map.entry("Mar", Month.MARCH),
            Map.entry("Apr", Month.APRIL),
            Map.entry("May", Month.MAY),
            Map.entry("Jun", Month.JUNE),
            Map.entry("Jul", Month.JULY),
            Map.entry("Aug", Month.AUGUST),
            Map.entry("Sep", Month.SEPTEMBER),
            Map.entry("Oct", Month.OCTOBER),
            Map.entry("Nov", Month.NOVEMBER),
            Map.entry("Dec", Month.DECEMBER));

    private static final String SHORT_WEEKDAY = "(?<weekday>" + String.join("|", SHORT_WEEKDAYS) + ")";
    private static final String LONG_WEEKDAY = "(?<weekday>" + String.join("|", LONG_WEEKDAYS) + ")";
    private static final String MONTH = "(?<month>" + String.join("|", MONTHS.keySet()) + ")";
    private static final String DAY = "(?<day>[0-9]{2})";
    private static final String YEAR = "(?<year>[0-9]{4})";
    private static final String TIME = "(?<hour>[0-9]{2}):(?<minute>[0-9]{2}):(?<second>[0-9]{2})";
    // IMF-fixdate requires two day digits, while RFC_1123_DATE_TIME accepts one.
    private static final Pattern IMF =
            Pattern.compile(SHORT_WEEKDAY + ", " + DAY + " " + MONTH + " " + YEAR + " " + TIME + " GMT");
    private static final Pattern RFC_850 =
            Pattern.compile(LONG_WEEKDAY + ", " + DAY + "-" + MONTH + "-(?<year>[0-9]{2}) " + TIME + " GMT");
    private static final Pattern ASCTIME =
            Pattern.compile(SHORT_WEEKDAY + " " + MONTH + " (?<day>[0-9]{2}| [0-9]) " + TIME + " " + YEAR);

    private HttpDate() {}

    static @Nullable Instant parse(String value, Instant now) {
        try {
            Matcher preferred = IMF.matcher(value);
            if (preferred.matches()) {
                return toInstant(preferred, null);
            }
            Matcher obsolete = RFC_850.matcher(value);
            if (obsolete.matches()) {
                return toInstant(obsolete, now.atOffset(ZoneOffset.UTC).plusYears(50));
            }
            Matcher asctime = ASCTIME.matcher(value);
            if (asctime.matches()) {
                return toInstant(asctime, null);
            }
        } catch (DateTimeException invalid) {
            return null;
        }
        return null;
    }

    private static @Nullable Instant toInstant(Matcher date, @Nullable OffsetDateTime latest) {
        int year = Integer.parseInt(date.group("year"));
        Month month = Objects.requireNonNull(MONTHS.get(date.group("month")));
        int day = Integer.parseInt(date.group("day").stripLeading());
        int hour = Integer.parseInt(date.group("hour"));
        int minute = Integer.parseInt(date.group("minute"));
        int second = Integer.parseInt(date.group("second"));
        if (second > 60 || second == 60 && (hour != 23 || minute != 59)) {
            return null;
        }
        LocalTime time = LocalTime.of(hour, minute, Math.min(second, 59));
        if (latest != null) {
            year = Math.floorDiv(latest.getYear(), 100) * 100 + year;
            if (year > latest.getYear()
                    || year == latest.getYear() && isAfterBoundary(month, day, time, second == 60, latest)) {
                year -= 100;
            }
        }
        LocalDate calendarDate = LocalDate.of(year, month, day);
        String[] weekdays = latest == null ? SHORT_WEEKDAYS : LONG_WEEKDAYS;
        if (!weekdays[calendarDate.getDayOfWeek().getValue() - 1].equals(date.group("weekday"))) {
            return null;
        }
        return calendarDate.atTime(time).toInstant(ZoneOffset.UTC).plusSeconds(second == 60 ? 1 : 0);
    }

    private static boolean isAfterBoundary(
            Month month, int day, LocalTime time, boolean leapSecond, OffsetDateTime latest) {
        int monthOrder = month.compareTo(latest.getMonth());
        if (monthOrder != 0) {
            return monthOrder > 0;
        }
        int dayOrder = Integer.compare(day, latest.getDayOfMonth());
        return dayOrder > 0 || dayOrder == 0 && (leapSecond || time.isAfter(latest.toLocalTime()));
    }
}
