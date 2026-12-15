package org.libprunus.crypto.zip;

import static org.libprunus.crypto.zip.ZipWriteRefusal.Operation.ADD;

import org.jspecify.annotations.Nullable;
import org.libprunus.core.text.Utf16;
import org.libprunus.core.text.Utf8;

public final class ZipEntryName {
    private static final int MAXIMUM_UTF8_BYTES = 65_535;
    private static final char SEPARATOR = '/';

    private ZipEntryName() {}

    public static @Nullable Refusal check(String name, int maximumUtf8Bytes) {
        return check(name, Math.min(maximumUtf8Bytes, MAXIMUM_UTF8_BYTES), true, true);
    }

    public static boolean isForbiddenInSegment(int codePoint) {
        return codePoint == SEPARATOR || isBackslash(codePoint) || Character.isISOControl(codePoint);
    }

    static @Nullable Refusal check(String name, boolean forbidControlCharacters, boolean forbidDotSegments) {
        return check(name, MAXIMUM_UTF8_BYTES, forbidControlCharacters, forbidDotSegments);
    }

    private static @Nullable Refusal check(
            String name, int maximumUtf8Bytes, boolean forbidControlCharacters, boolean forbidDotSegments) {
        if (name.length() >= 2 && name.charAt(1) == ':' && isAsciiLetter(name.charAt(0))) {
            return Refusal.DRIVE_LETTER;
        }
        int segmentStart = 0;
        long bytes = 0;
        for (int index = 0; index < name.length(); ) {
            int scalar = name.codePointAt(index);
            if (forbidControlCharacters && Character.isISOControl(scalar)) {
                return Refusal.CONTROL_CHARACTER;
            }
            if (!Utf16.isScalar(scalar)) {
                return Refusal.UNICODE;
            }
            if (isBackslash(scalar)) {
                return Refusal.BACKSLASH;
            }
            if (scalar == SEPARATOR) {
                Refusal refusal = segmentRefusal(name, segmentStart, index, forbidDotSegments);
                if (refusal != null) {
                    return refusal;
                }
                segmentStart = index + 1;
            }
            bytes += Utf8.width(scalar);
            index += Character.charCount(scalar);
        }
        Refusal refusal = segmentRefusal(name, segmentStart, name.length(), forbidDotSegments);
        if (refusal != null) {
            return refusal;
        }
        return bytes > maximumUtf8Bytes ? Refusal.UTF8_LENGTH : null;
    }

    private static @Nullable Refusal segmentRefusal(String name, int start, int end, boolean forbidDotSegments) {
        int length = end - start;
        if (length == 0) {
            return Refusal.EMPTY_SEGMENT;
        }
        if (forbidDotSegments
                && name.charAt(start) == '.'
                && (length == 1 || (length == 2 && name.charAt(start + 1) == '.'))) {
            return Refusal.DOT_SEGMENT;
        }
        return null;
    }

    private static boolean isAsciiLetter(char character) {
        return (character >= 'A' && character <= 'Z') || (character >= 'a' && character <= 'z');
    }

    private static boolean isBackslash(int codePoint) {
        return codePoint == '\\';
    }

    public enum Refusal {
        EMPTY_SEGMENT(ZipWriteRefusal.ENTRY_NAME_EMPTY_SEGMENT, "it has an empty segment"),
        BACKSLASH(ZipWriteRefusal.ENTRY_NAME_BACKSLASH, "it contains a backslash"),
        DRIVE_LETTER(ZipWriteRefusal.ENTRY_NAME_DRIVE_LETTER, "it starts with a drive or device letter"),
        UNICODE(ZipWriteRefusal.ENTRY_NAME_UNICODE, "it is not well-formed Unicode"),
        UTF8_LENGTH(ZipWriteRefusal.ENTRY_NAME_UTF8_LENGTH, "it is longer than " + MAXIMUM_UTF8_BYTES + " UTF-8 bytes"),
        CONTROL_CHARACTER(ZipWriterRule.NO_CONTROL_CHARACTERS, "it contains a control character"),
        DOT_SEGMENT(ZipWriterRule.NO_DOT_SEGMENTS, "it has a dot segment");

        private final Enum<?> rule;
        private final String reason;

        Refusal(Enum<?> rule, String reason) {
            this.rule = rule;
            this.reason = reason;
        }

        IllegalArgumentException exception() {
            return ZipWriteRefusal.exception(rule, ADD, "Not a valid entry name: " + reason);
        }
    }
}
