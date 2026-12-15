package org.libprunus.document.word.structure.content

import spock.lang.Specification

class WordCharactersSpec extends Specification {

    // Rows name their characters by code point: a raw non-character or lone surrogate in an iteration name
    // becomes an unusable file name in the test report.
    private static String text(List<Integer> codePoints) {
        new String(codePoints as int[], 0, codePoints.size())
    }

    private static List<Integer> ascii(String value) {
        value.codePoints().boxed().toList()
    }

    def 'text holding only characters XML 1.0 allows is accepted'() {
        expect:
        WordCharacters.isStorable(text(codePoints))

        where:
        codePoints << [
            [],
            ascii('plain text'),
            ascii('tab\there\nnew line\r\nand return'),
            [0x5A, 0xFC, 0x72, 0x69, 0x63, 0x68, 0x20, 0x2602, 0x20, 0x65E5, 0x672C, 0x8A9E],
            [0x1F600],
            ascii('edge ') + [0x20, 0xD7FF, 0x20, 0xE000, 0x20, 0xFFFD],
            ascii('a') + [0x10FFFF]
        ]
    }

    def 'a character XML 1.0 cannot hold makes the text unstorable wherever it stands'() {
        expect:
        !WordCharacters.isStorable(text(ascii('group ') + [codePoint] + ascii(' tail')))

        where:
        codePoint << [0x0, 0x1, 0x8, 0xB, 0xC, 0xE, 0x1F, 0xFFFE, 0xFFFF, 0xD800, 0xDBFF, 0xDC00, 0xDFFF]
    }

    def 'surrogates that are not a high surrogate followed by a low surrogate make the text unstorable wherever they stand'() {
        expect:
        !WordCharacters.isStorable(text(codePoints))

        where:
        codePoints << [
            [0xD83D],
            [0xD83D, 0x78],
            [0x78, 0xDE00],
            [0xD83D, 0xD83D, 0xDE00],
            [0xDE00, 0xD83D]
        ]
    }
}
