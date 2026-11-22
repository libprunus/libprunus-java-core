package org.libprunus.crypto.zip;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

final class EntryNames {
    private static final int MAXIMUM_UTF8_BYTES = 65535;
    private static final char SEPARATOR = '/';
    private static final char DOT = '.';
    private static final String REFUSAL_PREFIX = "Not a valid entry name: ";

    private final Set<String> admitted = new HashSet<>();

    /** Returns the UTF-8 bytes of a name that is fit to write, and remembers it; refuses anything else. */
    byte[] admit(String name) {
        requireWellFormed(name);
        byte[] encoded = name.getBytes(StandardCharsets.UTF_8);
        if (encoded.length > MAXIMUM_UTF8_BYTES) {
            throw refusal("it is longer than " + MAXIMUM_UTF8_BYTES + " UTF-8 bytes");
        }
        if (!admitted.add(name)) {
            throw refusal("it duplicates an earlier entry");
        }
        return encoded;
    }

    private static void requireWellFormed(String name) {
        int segmentStart = 0;
        for (int index = 0; index < name.length(); index++) {
            char character = name.charAt(index);
            if (Character.isISOControl(character)) {
                throw refusal("it contains a control character");
            }
            if (Character.isSurrogate(character)) {
                if (!Character.isHighSurrogate(character)
                        || index + 1 == name.length()
                        || !Character.isLowSurrogate(name.charAt(index + 1))) {
                    throw refusal("it is not well-formed Unicode");
                }
                index++;
            }
            if (character == '\\') {
                throw refusal("it contains a backslash");
            }
            if (character == SEPARATOR) {
                requireUsableSegment(name, segmentStart, index);
                segmentStart = index + 1;
            }
        }
        requireUsableSegment(name, segmentStart, name.length());
    }

    private static void requireUsableSegment(String name, int start, int end) {
        int length = end - start;
        if (length == 0) {
            throw refusal("it has an empty segment");
        }
        boolean onlyDots = name.charAt(start) == DOT && (length == 1 || (length == 2 && name.charAt(start + 1) == DOT));
        if (onlyDots) {
            throw refusal("it has a dot segment");
        }
    }

    private static IllegalArgumentException refusal(String reason) {
        return new IllegalArgumentException(REFUSAL_PREFIX + reason);
    }
}
