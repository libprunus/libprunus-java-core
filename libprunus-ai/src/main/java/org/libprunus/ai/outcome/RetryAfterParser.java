package org.libprunus.ai.outcome;

import static org.libprunus.ai.construction.Validation.OUTCOME;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.core.text.Utf8;

final class RetryAfterParser {

    private RetryAfterParser() {}

    static RetryAfter parse(List<String> fields, int maximumFieldBytes, Instant observedAt) {
        OUTCOME.requirePositive(maximumFieldBytes, "retry after field limit");
        if (fields.isEmpty()) {
            return new RetryAfter.Missing();
        }
        if (fields.size() != 1) {
            return invalid(RefusalRule.DUPLICATE_FIELDS);
        }
        String original = fields.getFirst();
        var refusal = Utf8.checkWithin(original, maximumFieldBytes);
        if (refusal != null) {
            return invalid(RefusalRule.fromUtf8(refusal));
        }
        int start = 0;
        int end = original.length();
        while (start < end && whitespace(original.charAt(start))) {
            start++;
        }
        while (end > start && whitespace(original.charAt(end - 1))) {
            end--;
        }
        if (start == end) {
            return invalid(RefusalRule.BLANK_FIELD);
        }
        long seconds = 0;
        boolean overflow = false;
        for (int index = start; index < end; index++) {
            int digit = original.charAt(index) - '0';
            if (digit < 0 || digit > 9) {
                return dateDelay(original.substring(start, end), observedAt);
            }
            if (!overflow) {
                overflow = seconds > (Long.MAX_VALUE - digit) / 10;
                if (!overflow) {
                    seconds = seconds * 10 + digit;
                }
            }
        }
        return overflow
                ? new RetryAfter.TooLarge(new RetryDelayOriginal(original))
                : new RetryAfter.Valid(Duration.ofSeconds(seconds));
    }

    private static RetryAfter dateDelay(String field, Instant observedAt) {
        Instant date = HttpDate.parse(field, observedAt);
        if (date == null) {
            return invalid(RefusalRule.MALFORMED_FIELD);
        }
        return new RetryAfter.Valid(date.isAfter(observedAt) ? Duration.between(observedAt, date) : Duration.ZERO);
    }

    private static RetryAfter.Invalid invalid(RefusalRule rule) {
        OUTCOME.logRefusal(rule, "retry after field");
        return new RetryAfter.Invalid();
    }

    private static boolean whitespace(char value) {
        return value == ' ' || value == '\t';
    }
}
