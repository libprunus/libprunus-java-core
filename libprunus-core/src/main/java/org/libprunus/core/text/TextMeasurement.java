package org.libprunus.core.text;

/** A single stream's decoded length, including a provisional charge for a trailing high surrogate. */
public final class TextMeasurement {
    private long codePoints;
    private long utf8Bytes;
    private char pendingHigh;

    public TextMeasurement() {}

    public static int compareCodePoints(String first, String second) {
        int index = 0;
        while (index < first.length() && index < second.length()) {
            int left = first.codePointAt(index);
            int right = second.codePointAt(index);
            if (left != right) {
                return Integer.compare(left, right);
            }
            index += Character.charCount(left);
        }
        return Integer.compare(first.length(), second.length());
    }

    public void append(CharSequence chunk) {
        for (int index = 0; index < chunk.length(); index++) {
            char unit = chunk.charAt(index);
            if (pendingHigh != 0 && Character.isLowSurrogate(unit)) {
                utf8Bytes += Utf8.width(Character.toCodePoint(pendingHigh, unit)) - Utf8.width(pendingHigh);
            } else {
                codePoints++;
                utf8Bytes += Utf8.width(unit);
            }
            pendingHigh = Character.isHighSurrogate(unit) ? unit : 0;
        }
    }

    public long codePoints() {
        return codePoints;
    }

    public long utf8Bytes() {
        return utf8Bytes;
    }
}
