package org.libprunus.json.type;

import java.util.regex.Pattern;
import org.libprunus.core.decimal.DecimalCalculation;
import org.libprunus.core.text.TextValidation;

final class TextRules {
    private static final Pattern INTEGER = Pattern.compile("-?(?:0|[1-9][0-9]*)");
    private static final Pattern DATE = Pattern.compile("(?!0000)[0-9]{4}-[0-9]{2}-[0-9]{2}");
    private static final Pattern MOMENT = Pattern.compile(
            DATE.pattern()
                    + "T(?:[01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9](?:\\.[0-9]{1,6})?(?:Z|(?!-00:00)[+-](?:(?:0[0-9]|1[0-3]):[0-5][0-9]|14:00))");
    static final String SINGLE_LINE = TextValidation.SINGLE_LINE_PATTERN;

    private TextRules() {}

    static boolean integer(String value) {
        return INTEGER.matcher(value).matches();
    }

    static boolean decimal(String value) {
        if (!DecimalCalculation.valid(value)) return false;
        new java.math.BigDecimal(value);
        return true;
    }

    static boolean date(String value) {
        if (!DATE.matcher(value).matches()) return false;
        int month = Integer.parseInt(value, 5, 7, 10);
        int day = Integer.parseInt(value, 8, 10, 10);
        if (month < 1
                || month > 12
                || day < 1
                || day
                        > java.time.YearMonth.of(Integer.parseInt(value, 0, 4, 10), month)
                                .lengthOfMonth()) return false;
        return java.time.LocalDate.parse(value).getYear() > 0;
    }

    static boolean moment(String value) {
        if (!MOMENT.matcher(value).matches() || !date(value.substring(0, 10))) return false;
        return java.time.OffsetDateTime.parse(value).getYear() > 0;
    }

    static boolean ending(String suffix) {
        return !suffix.isEmpty() && suffix.chars().allMatch(c -> c < 128 && c != '.');
    }

    static boolean singleLine(String value) {
        return TextValidation.check(value, TextValidation.Lines.SINGLE).valid();
    }

    static boolean visible(String value) {
        var checked = TextValidation.check(value, TextValidation.Lines.SINGLE);
        return checked.valid() && checked.visible();
    }
}
