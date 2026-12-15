package org.libprunus.core.text;

import org.jspecify.annotations.Nullable;
import org.libprunus.core.annotation.NotApi;

@NotApi
public final class Utf8 {

    @NotApi
    public sealed interface Result permits Measured, Refused {}

    @NotApi
    public static final class Measured implements Result {
        private int bytes;

        public Measured() {}

        public int bytes() {
            return bytes;
        }
    }

    @NotApi
    public enum Refused implements Result, Written {
        MALFORMED_UTF16,
        BYTE_LIMIT_EXCEEDED
    }

    @NotApi
    public sealed interface Written permits Complete, Refused {}

    @NotApi
    public enum Complete implements Written {
        INSTANCE
    }

    @NotApi
    public static final class Counter {
        private final int maximumBytes;
        private int bytes;
        private char pendingHigh;

        public Counter(int maximumBytes) {
            this.maximumBytes = maximumBytes;
        }

        public int bytes() {
            return bytes;
        }

        public boolean endsOnScalar() {
            return pendingHigh == 0;
        }

        /** A refusal leaves the counter unusable; a high surrogate at {@code end} pairs with the next call. */
        public @Nullable Refused spend(String text, int start, int end) {
            for (int index = start; index < end; index++) {
                char unit = text.charAt(index);
                int scalar = unit;
                if (pendingHigh != 0) {
                    if (!Character.isLowSurrogate(unit)) {
                        return Refused.MALFORMED_UTF16;
                    }
                    scalar = Character.toCodePoint(pendingHigh, unit);
                    pendingHigh = 0;
                } else if (Character.isHighSurrogate(unit)) {
                    pendingHigh = unit;
                    continue;
                } else if (!Utf16.isScalar(scalar)) {
                    return Refused.MALFORMED_UTF16;
                }
                int width = width(scalar);
                if (width > maximumBytes - bytes) {
                    return Refused.BYTE_LIMIT_EXCEEDED;
                }
                bytes += width;
            }
            return null;
        }
    }

    private Utf8() {}

    @NotApi
    public static int width(int scalar) {
        if (scalar < 0x80) {
            return 1;
        }
        if (scalar < 0x800) {
            return 2;
        }
        return scalar < Character.MIN_SUPPLEMENTARY_CODE_POINT ? 3 : 4;
    }

    /** Counts an isolated surrogate as three bytes and pairs surrogates only inside {@code text[start, end)}. */
    @NotApi
    public static int lenientBytes(String text, int start, int end) {
        int bytes = 0;
        for (int index = start; index < end; index++) {
            char unit = text.charAt(index);
            boolean paired = Character.isHighSurrogate(unit)
                    && index + 1 < end
                    && Character.isLowSurrogate(text.charAt(index + 1));
            if (paired) {
                index++;
                bytes += 4;
            } else {
                bytes += width(unit);
            }
        }
        return bytes;
    }

    @NotApi
    public static boolean isWellFormed(String text) {
        for (int index = 0; index < text.length(); ) {
            int scalar = text.codePointAt(index);
            if (!Utf16.isScalar(scalar)) {
                return false;
            }
            index += Character.charCount(scalar);
        }
        return true;
    }

    @NotApi
    public static @Nullable Refused checkWithin(String text, int maximumBytes) {
        return checkWithin(text, maximumBytes, null);
    }

    /**
     * Returns the supplied measurement on success. A refusal leaves its byte count untouched.
     * This call writes to {@code measured}, which must stay confined to one thread.
     */
    @NotApi
    public static Result measureWithin(String text, int maximumBytes, Measured measured) {
        Refused refusal = checkWithin(text, maximumBytes, measured);
        return refusal == null ? measured : refusal;
    }

    private static @Nullable Refused checkWithin(String text, int maximumBytes, @Nullable Measured measured) {
        if (maximumBytes < 0) {
            return Refused.BYTE_LIMIT_EXCEEDED;
        }
        int bytes = 0;
        for (int index = 0; index < text.length(); ) {
            int scalar = text.codePointAt(index);
            if (!Utf16.isScalar(scalar)) {
                return Refused.MALFORMED_UTF16;
            }
            int width = width(scalar);
            if (width > maximumBytes - bytes) {
                return Refused.BYTE_LIMIT_EXCEEDED;
            }
            bytes += width;
            index += Character.charCount(scalar);
        }
        if (measured != null) {
            measured.bytes = bytes;
        }
        return null;
    }
}
