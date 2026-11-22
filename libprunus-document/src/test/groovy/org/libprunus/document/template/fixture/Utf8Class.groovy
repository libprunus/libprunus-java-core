package org.libprunus.document.template.fixture

import java.nio.charset.StandardCharsets

enum Utf8Class {
    ASCII('a'),
    LAST_ASCII(Character.toString(0x7F)),
    FIRST_TWO_BYTE(Character.toString(0x80)),
    MID_TWO_BYTE('é'),
    LAST_TWO_BYTE(Character.toString(0x7FF)),
    FIRST_THREE_BYTE(Character.toString(0x800)),
    MID_THREE_BYTE('€'),
    LAST_BMP(Character.toString(0xFFFF)),
    SURROGATE_PAIR('😀'),
    LONE_HIGH_SURROGATE(String.valueOf((char) 0xD83D)),
    LONE_LOW_SURROGATE(String.valueOf((char) 0xDE00))

    static final int LONE_SURROGATE_BYTES = 3

    final String sample

    Utf8Class(String sample) {
        this.sample = sample
    }

    int countedBytes() {
        this in [LONE_HIGH_SURROGATE, LONE_LOW_SURROGATE] ? LONE_SURROGATE_BYTES : sample.getBytes(StandardCharsets.UTF_8).length
    }

    boolean isWellFormed() {
        !(this in [LONE_HIGH_SURROGATE, LONE_LOW_SURROGATE])
    }
}
