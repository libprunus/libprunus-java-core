package org.libprunus.document.archive;

import static org.libprunus.document.archive.ArchiveNames.MAXIMUM_SEGMENT_UTF8_BYTES;

import org.jspecify.annotations.Nullable;
import org.libprunus.crypto.zip.ZipEntryName;

final class ArchiveSegment {
    private ArchiveSegment() {}

    static @Nullable String finalSegment(String path) {
        int end = path.length();
        int start = end;
        while (start > 0 && path.charAt(start - 1) != '/') {
            if (end - start == MAXIMUM_SEGMENT_UTF8_BYTES) {
                return null;
            }
            start--;
        }
        String segment = path.substring(start);
        return ZipEntryName.check(segment, MAXIMUM_SEGMENT_UTF8_BYTES) == null && isWindowsPortable(segment)
                ? segment
                : null;
    }

    static @Nullable ExportSegment exportSegment(ExportName name) {
        String suffix = name.suffix();
        if (!suffix.isEmpty()
                && (suffix.length() < 2
                        || suffix.length() >= MAXIMUM_SEGMENT_UTF8_BYTES
                        || suffix.charAt(0) != '.'
                        || suffix.indexOf('.', 1) >= 0
                        || suffix.indexOf('/') >= 0)) {
            return null;
        }
        int suffixBytes = 0;
        for (int index = 0; index < suffix.length(); ) {
            int codePoint = suffix.codePointAt(index);
            suffixBytes += utf8Bytes(codePoint);
            index += Character.charCount(codePoint);
        }
        int remaining = MAXIMUM_SEGMENT_UTF8_BYTES - suffixBytes;
        if (remaining <= 0) {
            return null;
        }
        String stem = name.stem();
        StringBuilder prefix = new StringBuilder(Math.min(stem.length(), remaining));
        int prefixBytes = 0;
        for (int index = 0; remaining > 0 && index < stem.length(); ) {
            int codePoint = stem.codePointAt(index);
            int safeCodePoint = ZipEntryName.isForbiddenInSegment(codePoint) ? '_' : codePoint;
            int bytes = utf8Bytes(safeCodePoint);
            if (bytes > remaining) {
                break;
            }
            prefix.appendCodePoint(safeCodePoint);
            prefixBytes += bytes;
            remaining -= bytes;
            index += Character.charCount(codePoint);
        }
        return new ExportSegment(prefix.toString(), prefixBytes, suffix, suffixBytes);
    }

    private static boolean isWindowsPortable(String segment) {
        int firstDot = segment.length();
        for (int index = 0; index < segment.length(); index++) {
            char character = segment.charAt(index);
            if (character == ':') {
                return false;
            }
            if (character == '.') {
                firstDot = Math.min(firstDot, index);
                if (index > 0 && isTrailingWindowsCharacter(segment.charAt(index - 1))) {
                    return false;
                }
            }
        }
        return !isTrailingWindowsCharacter(segment.charAt(segment.length() - 1)) && !isWindowsDevice(segment, firstDot);
    }

    private static boolean isTrailingWindowsCharacter(char character) {
        return character == '.' || character == ' ';
    }

    private static boolean isWindowsDevice(String segment, int length) {
        if (length == 3) {
            return segment.regionMatches(true, 0, "CON", 0, length)
                    || segment.regionMatches(true, 0, "PRN", 0, length)
                    || segment.regionMatches(true, 0, "AUX", 0, length)
                    || segment.regionMatches(true, 0, "NUL", 0, length);
        }
        if (length == 4
                && (segment.regionMatches(true, 0, "COM", 0, 3) || segment.regionMatches(true, 0, "LPT", 0, 3))) {
            char digit = segment.charAt(3);
            return (digit >= '1' && digit <= '9') || digit == '¹' || digit == '²' || digit == '³';
        }
        return false;
    }

    private static int utf8Bytes(int codePoint) {
        if (codePoint <= 0x7F) {
            return 1;
        }
        if (codePoint <= 0x7FF) {
            return 2;
        }
        return codePoint <= 0xFFFF ? 3 : 4;
    }

    record ExportSegment(String stemPrefix, int stemBytes, String suffix, int suffixBytes) {
        @Nullable
        String unnumbered() {
            if (stemPrefix.isEmpty()) {
                return null;
            }
            String candidate = stemPrefix + suffix;
            return ZipEntryName.check(candidate, MAXIMUM_SEGMENT_UTF8_BYTES) == null && isWindowsPortable(candidate)
                    ? candidate
                    : null;
        }

        @Nullable
        String numbered(long number) {
            String numbering = " (" + number + ")";
            int maximumStemBytes = MAXIMUM_SEGMENT_UTF8_BYTES - suffixBytes - numbering.length();
            int end = stemPrefix.length();
            int bytes = stemBytes;
            while (end > 0 && bytes > maximumStemBytes) {
                int codePoint = stemPrefix.codePointBefore(end);
                bytes -= utf8Bytes(codePoint);
                end -= Character.charCount(codePoint);
            }
            if (end == 0) return null;
            String candidate = stemPrefix.substring(0, end) + numbering + suffix;
            return ZipEntryName.check(candidate, MAXIMUM_SEGMENT_UTF8_BYTES) == null && isWindowsPortable(candidate)
                    ? candidate
                    : null;
        }
    }
}
