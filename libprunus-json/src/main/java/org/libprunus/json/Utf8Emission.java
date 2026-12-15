package org.libprunus.json;

import org.jspecify.annotations.Nullable;

final class Utf8Emission {

    private static final int SCRATCH_BYTES = 4096;
    private static final String HEX_DIGITS = "0123456789abcdef";

    private final JsonOutput output;
    private byte @Nullable [] scratch;

    Utf8Emission(JsonOutput output) {
        this.output = output;
    }

    boolean writeAscii(String text) {
        int length = text.length();
        byte[] buffer = scratch();
        for (int start = 0; start < length; ) {
            int sliceLength = Math.min(buffer.length, length - start);
            for (int index = 0; index < sliceLength; index++) {
                buffer[index] = (byte) text.charAt(start + index);
            }
            if (!output.write(buffer, sliceLength)) {
                return false;
            }
            start += sliceLength;
        }
        return true;
    }

    boolean writeUnescaped(QuotedText fragment) {
        byte[] buffer = scratch();
        String text = fragment.source();
        int end = fragment.endIndex();
        int length = 0;
        for (int index = fragment.startIndex(); index < end; ) {
            int codePoint = text.codePointAt(index);
            int width = width(codePoint);
            if (width > buffer.length - length) {
                if (!output.write(buffer, length)) {
                    return false;
                }
                length = 0;
            }
            switch (width) {
                case 1 -> buffer[length] = (byte) codePoint;
                case 2 -> buffer[length] = (byte) (0xC0 | (codePoint >>> 6));
                case 3 -> {
                    buffer[length] = (byte) (0xE0 | (codePoint >>> 12));
                    buffer[length + 1] = continuation(codePoint >>> 6);
                }
                case 4 -> {
                    buffer[length] = (byte) (0xF0 | (codePoint >>> 18));
                    buffer[length + 1] = continuation(codePoint >>> 12);
                    buffer[length + 2] = continuation(codePoint >>> 6);
                }
                default -> throw new IllegalStateException("invalid UTF-8 width");
            }
            length += width;
            if (width > 1) {
                buffer[length - 1] = continuation(codePoint);
            }
            index += Character.charCount(codePoint);
        }
        return length == 0 || output.write(buffer, length);
    }

    boolean writeEscape(QuotedText fragment) {
        JsonEscape escape = fragment.escape();
        String spelling = escape.spelling();
        if (escape != JsonEscape.HEX) {
            return writeAscii(spelling);
        }
        byte[] buffer = scratch();
        int codePoint = fragment.escapedCodePoint();
        int prefixLength = spelling.length() - 2;
        for (int index = 0; index < prefixLength; index++) {
            buffer[index] = (byte) spelling.charAt(index);
        }
        buffer[prefixLength] = (byte) HEX_DIGITS.charAt(codePoint >>> 4);
        buffer[prefixLength + 1] = (byte) HEX_DIGITS.charAt(codePoint & 0xF);
        return output.write(buffer, spelling.length());
    }

    private byte[] scratch() {
        byte[] buffer = scratch;
        if (buffer == null) {
            buffer = new byte[SCRATCH_BYTES];
            scratch = buffer;
        }
        return buffer;
    }

    private static int width(int codePoint) {
        if (codePoint <= 0x7F) {
            return 1;
        }
        if (codePoint <= 0x7FF) {
            return 2;
        }
        return codePoint <= 0xFFFF ? 3 : 4;
    }

    private static byte continuation(int bits) {
        return (byte) (0x80 | (bits & 0x3F));
    }
}
