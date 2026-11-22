package org.libprunus.document.word.fixture

// Named by code point: a raw control character, non-character or lone surrogate in an iteration name becomes an
// unusable file name in the test report.
final class IllegalCharacters {
    static final List<Integer> ILLEGAL = [0x1, 0x8, 0x1F, 0xFFFE, 0xFFFF, 0xD800, 0xDC00, 0xD83C]

    private IllegalCharacters() {}

    static String character(int codePoint) {
        String.valueOf((char) codePoint)
    }
}
