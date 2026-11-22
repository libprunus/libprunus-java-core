package org.libprunus.document.word;

import java.nio.charset.StandardCharsets;

final class MarkdownDestinations {
    private static final String UNESCAPED_PUNCTUATION = ":/?#@!$&'()*+,;=-._~";
    private static final char[] HEX_DIGITS = "0123456789ABCDEF".toCharArray();
    private static final int ESCAPE_LENGTH = 3;

    private MarkdownDestinations() {}

    // Percent-encoded as CommonMark's HTML output does; the package refuses a target that is not a URI.
    static String encoded(String destination) {
        StringBuilder encoded = new StringBuilder(destination.length());
        int index = 0;
        while (index < destination.length()) {
            char character = destination.charAt(index);
            if (isUnescaped(character) || isCompleteEscape(destination, index)) {
                encoded.append(character);
                index++;
            } else {
                int width = Character.charCount(destination.codePointAt(index));
                escape(encoded, destination.substring(index, index + width));
                index += width;
            }
        }
        return encoded.toString();
    }

    private static boolean isUnescaped(char character) {
        return character >= 'a' && character <= 'z'
                || character >= 'A' && character <= 'Z'
                || character >= '0' && character <= '9'
                || UNESCAPED_PUNCTUATION.indexOf(character) >= 0;
    }

    private static boolean isCompleteEscape(String text, int index) {
        return text.charAt(index) == '%'
                && index + ESCAPE_LENGTH <= text.length()
                && isHexDigit(text.charAt(index + 1))
                && isHexDigit(text.charAt(index + 2));
    }

    private static boolean isHexDigit(char character) {
        return character >= '0' && character <= '9'
                || character >= 'a' && character <= 'f'
                || character >= 'A' && character <= 'F';
    }

    private static void escape(StringBuilder encoded, String character) {
        for (byte octet : character.getBytes(StandardCharsets.UTF_8)) {
            encoded.append('%').append(HEX_DIGITS[(octet >> 4) & 0xF]).append(HEX_DIGITS[octet & 0xF]);
        }
    }
}
