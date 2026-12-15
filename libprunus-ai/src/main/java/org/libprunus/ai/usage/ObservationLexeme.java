package org.libprunus.ai.usage;

final class ObservationLexeme {

    private static final int MAX_DIGITS = Long.toString(Long.MAX_VALUE).length();
    private static final long INVALID = -1;
    static final long OVERFLOW = -2;

    private final CharSequence text;
    private final int length;
    private int index;
    private int significantDigits;
    private int lastNonzero;
    private long prefix;
    private int lastPrefixDigit;

    private ObservationLexeme(CharSequence text) {
        this.text = text;
        length = text.length();
    }

    static long count(CharSequence text) {
        return new ObservationLexeme(text).scan();
    }

    private long scan() {
        boolean negative = take('-');
        if (!take('0') && !digits()) {
            return INVALID;
        }
        int fractionalDigits = 0;
        if (take('.')) {
            int start = index;
            if (!digits()) {
                return INVALID;
            }
            fractionalDigits = index - start;
        }
        long exponent = 0;
        if (take('e') || take('E')) {
            boolean decreasing = take('-');
            if (!decreasing) {
                take('+');
            }
            long limit = (long) length + MAX_DIGITS;
            int start = index;
            while (index < length) {
                char digit = text.charAt(index);
                if (!isDigit(digit)) {
                    break;
                }
                exponent = Math.min(limit, exponent * 10 + digit - '0');
                index++;
            }
            if (index == start) {
                return INVALID;
            }
            if (decreasing) {
                exponent = -exponent;
            }
        }
        if (index != length) {
            return INVALID;
        }
        if (lastNonzero == 0) {
            return 0;
        }
        long zeros = significantDigits - lastNonzero + exponent - fractionalDigits;
        if (negative || zeros < 0) {
            return INVALID;
        }
        if (lastNonzero + zeros > MAX_DIGITS) {
            return OVERFLOW;
        }
        return integer(zeros);
    }

    private boolean digits() {
        int start = index;
        while (index < length) {
            char current = text.charAt(index);
            if (!isDigit(current)) {
                break;
            }
            index++;
            int digit = current - '0';
            if (significantDigits == 0 && digit == 0) {
                continue;
            }
            significantDigits++;
            if (digit != 0) {
                lastNonzero = significantDigits;
            }
            if (significantDigits < MAX_DIGITS) {
                prefix = prefix * 10 + digit;
            } else if (significantDigits == MAX_DIGITS) {
                lastPrefixDigit = digit;
            }
        }
        return index != start;
    }

    private long integer(long zeros) {
        long value = prefix;
        if (lastNonzero == MAX_DIGITS) {
            return append(value, lastPrefixDigit);
        }
        for (int count = Math.min(significantDigits, MAX_DIGITS - 1); count > lastNonzero; count--) {
            value /= 10;
        }
        for (long remaining = zeros; remaining > 1; remaining--) {
            value *= 10;
        }
        return zeros == 0 ? value : append(value, 0);
    }

    private static long append(long value, int digit) {
        return value <= (Long.MAX_VALUE - digit) / 10 ? value * 10 + digit : OVERFLOW;
    }

    private boolean take(char expected) {
        if (index < length && text.charAt(index) == expected) {
            index++;
            return true;
        }
        return false;
    }

    private static boolean isDigit(char character) {
        return character >= '0' && character <= '9';
    }
}
