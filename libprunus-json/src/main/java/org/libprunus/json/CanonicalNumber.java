package org.libprunus.json;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.jspecify.annotations.Nullable;

final class CanonicalNumber {

    private static final int MAXIMUM_FAST_PATH_INTEGER_DIGITS = 15;
    private static final int MAXIMUM_SIGNIFICANT_DIGITS = 17;
    private static final int MINIMUM_PLAIN_EXPONENT = -6;
    private static final int MAXIMUM_PLAIN_EXPONENT = 20;
    private static final int MINIMUM_NONZERO_BINARY64_DECIMAL_EXPONENT = -324;
    private static final int MAXIMUM_FINITE_BINARY64_DECIMAL_EXPONENT = 308;
    private static final int BINARY64_MIDPOINT_DECIMAL_PREFIX_DIGITS = 800;
    private static final int EXPONENT_BUFFER_CHARACTERS = 12;
    private static final long EXPONENT_SATURATION_MARGIN = 400;

    private CanonicalNumber() {}

    static @Nullable String render(String literal) {
        int signLength = literal.charAt(0) == '-' ? 1 : 0;
        int length = literal.length();
        if (length - signLength <= MAXIMUM_FAST_PATH_INTEGER_DIGITS) {
            int end = signLength;
            while (end < length && JsonNumberSpelling.digit(literal.charAt(end))) {
                end++;
            }
            if (end == length) {
                return signLength == 1 && length == 2 && literal.charAt(1) == '0' ? "0" : literal;
            }
        }

        double magnitude = magnitude(literal, signLength);
        if (!Double.isFinite(magnitude)) {
            return null;
        }
        if (magnitude == 0) {
            return "0";
        }
        BigDecimal shortest = shortestDecimal(magnitude).stripTrailingZeros();
        String digits = shortest.unscaledValue().toString();
        int exponent = digits.length() - shortest.scale() - 1;
        String spelling;
        if (exponent >= MINIMUM_PLAIN_EXPONENT && exponent <= MAXIMUM_PLAIN_EXPONENT) {
            spelling = shortest.toPlainString();
        } else {
            String significand = digits.length() == 1 ? digits : digits.charAt(0) + "." + digits.substring(1);
            spelling = significand + "e" + (exponent >= 0 ? "+" : "") + exponent;
        }
        return signLength == 0 ? spelling : "-" + spelling;
    }

    private static double magnitude(String literal, int firstDigit) {
        int length = literal.length();
        int fractionDigits = 0;
        int significantDigits = 0;
        int index = firstDigit;
        boolean fraction = false;
        boolean sticky = false;
        StringBuilder prefix = new StringBuilder(
                Math.min(length, BINARY64_MIDPOINT_DECIMAL_PREFIX_DIGITS) + EXPONENT_BUFFER_CHARACTERS);
        while (index < length) {
            char character = literal.charAt(index);
            if (character == 'e' || character == 'E') {
                break;
            }
            index++;
            if (character == '.') {
                fraction = true;
                continue;
            }
            if (fraction) {
                fractionDigits++;
            }
            if (significantDigits == 0 && character == '0') {
                continue;
            }
            significantDigits++;
            if (significantDigits <= BINARY64_MIDPOINT_DECIMAL_PREFIX_DIGITS) {
                prefix.append(character);
            } else if (character != '0') {
                sticky = true;
            }
        }
        if (significantDigits == 0) {
            return 0;
        }

        long exponent = index == length ? 0 : readExponent(literal, index + 1);
        long scientificExponent = exponent - fractionDigits + significantDigits - 1L;
        if (scientificExponent < MINIMUM_NONZERO_BINARY64_DECIMAL_EXPONENT) {
            return 0;
        }
        if (scientificExponent > MAXIMUM_FINITE_BINARY64_DECIMAL_EXPONENT) {
            return Double.POSITIVE_INFINITY;
        }
        if (sticky) {
            prefix.append('1');
        }
        long scaleExponent = scientificExponent - prefix.length() + 1;
        prefix.append('e').append(scaleExponent);
        return Double.parseDouble(prefix.toString());
    }

    private static long readExponent(String literal, int index) {
        char sign = literal.charAt(index);
        if (sign == '+' || sign == '-') {
            index++;
        }
        long exponent = 0;
        long saturation = literal.length() + EXPONENT_SATURATION_MARGIN;
        while (index < literal.length() && exponent < saturation) {
            exponent = Math.min(saturation, exponent * 10 + literal.charAt(index) - '0');
            index++;
        }
        return sign == '-' ? -exponent : exponent;
    }

    private static BigDecimal shortestDecimal(double magnitude) {
        BigDecimal exact = new BigDecimal(magnitude);
        int exponent = exact.precision() - exact.scale() - 1;
        for (int digits = 1; digits <= MAXIMUM_SIGNIFICANT_DIGITS; digits++) {
            int scale = digits - 1 - exponent;
            BigDecimal nearest = exact.setScale(scale, RoundingMode.HALF_EVEN);
            if (nearest.doubleValue() == magnitude) {
                return nearest;
            }
            RoundingMode oppositeSideOfExact = nearest.compareTo(exact) < 0 ? RoundingMode.CEILING : RoundingMode.FLOOR;
            BigDecimal oppositeCandidate = exact.setScale(scale, oppositeSideOfExact);
            if (oppositeCandidate.doubleValue() == magnitude) {
                return oppositeCandidate;
            }
        }
        throw new IllegalStateException("no round-tripping binary64 numeral");
    }
}
