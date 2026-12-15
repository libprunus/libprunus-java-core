package org.libprunus.json;

import java.nio.ByteBuffer;

final class Utf8CodePoints {

    static final long INCOMPLETE = -1;
    static final long INVALID = -2;
    static final int MAXIMUM_BYTES = 4;

    private static final int MISSING_BYTE = -1;

    private Utf8CodePoints() {}

    static long decode(byte[] bytes, int offset, int limit) {
        if (offset == limit) {
            return INCOMPLETE;
        }
        int lead = bytes[offset] & 0xFF;
        int length = sequenceLength(lead);
        if (length < 2) {
            return singleByteResult(lead, length);
        }
        int second = byteAt(bytes, offset + 1, limit);
        int third = length >= 3 ? byteAt(bytes, offset + 2, limit) : MISSING_BYTE;
        int fourth = length == 4 ? byteAt(bytes, offset + 3, limit) : MISSING_BYTE;
        return decodeMultibyte(lead, length, second, third, fourth);
    }

    static long decode(ByteBuffer bytes, int offset, int limit) {
        if (offset == limit) {
            return INCOMPLETE;
        }
        int lead = bytes.get(offset) & 0xFF;
        int length = sequenceLength(lead);
        if (length < 2) {
            return singleByteResult(lead, length);
        }
        int second = byteAt(bytes, offset + 1, limit);
        int third = length >= 3 ? byteAt(bytes, offset + 2, limit) : MISSING_BYTE;
        int fourth = length == 4 ? byteAt(bytes, offset + 3, limit) : MISSING_BYTE;
        return decodeMultibyte(lead, length, second, third, fourth);
    }

    static int codePoint(long decoded) {
        return (int) (decoded >>> 32);
    }

    static int byteLength(long decoded) {
        return (int) decoded;
    }

    private static int byteAt(byte[] bytes, int index, int limit) {
        return index < limit ? bytes[index] & 0xFF : MISSING_BYTE;
    }

    private static int byteAt(ByteBuffer bytes, int index, int limit) {
        return index < limit ? bytes.get(index) & 0xFF : MISSING_BYTE;
    }

    private static int sequenceLength(int lead) {
        if (lead <= 0x7F) {
            return 1;
        }
        if (lead >= 0xC2 && lead <= 0xDF) {
            return 2;
        }
        if (lead >= 0xE0 && lead <= 0xEF) {
            return 3;
        }
        if (lead >= 0xF0 && lead <= 0xF4) {
            return 4;
        }
        return 0;
    }

    private static long singleByteResult(int lead, int length) {
        return length == 1 ? pack(lead, length) : INVALID;
    }

    private static long decodeMultibyte(int lead, int length, int second, int third, int fourth) {
        if (second == MISSING_BYTE) {
            return INCOMPLETE;
        }
        if (!isContinuation(second)
                || lead == 0xE0 && second < 0xA0
                || lead == 0xED && second >= 0xA0
                || lead == 0xF0 && second < 0x90
                || lead == 0xF4 && second >= 0x90) {
            return INVALID;
        }

        int codePoint = lead & (0x7F >>> length);
        codePoint = appendContinuation(codePoint, second);
        if (length == 2) {
            return pack(codePoint, length);
        }
        if (third == MISSING_BYTE) {
            return INCOMPLETE;
        }
        if (!isContinuation(third)) {
            return INVALID;
        }

        codePoint = appendContinuation(codePoint, third);
        if (length == 3) {
            return pack(codePoint, length);
        }
        if (fourth == MISSING_BYTE) {
            return INCOMPLETE;
        }
        if (!isContinuation(fourth)) {
            return INVALID;
        }
        return pack(appendContinuation(codePoint, fourth), length);
    }

    private static boolean isContinuation(int value) {
        return value >= 0x80 && value <= 0xBF;
    }

    private static int appendContinuation(int codePoint, int continuation) {
        return (codePoint << 6) | (continuation & 0x3F);
    }

    private static long pack(int codePoint, int length) {
        return ((long) codePoint << 32) | length;
    }
}
