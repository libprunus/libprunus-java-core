package org.libprunus.json

import java.nio.ByteBuffer
import spock.lang.Specification

class Utf8CodePointsSpec extends Specification {

    private enum Overload {
        ARRAY,
        BUFFER
    }

    private static long packed(int codePoint, int length) {
        ((long) codePoint << 32) | length
    }

    private static long decoded(Overload overload, byte[] bytes, int offset, int limit) {
        switch (overload) {
            case Overload.ARRAY:
                return Utf8CodePoints.decode(bytes, offset, limit)
            case Overload.BUFFER:
                return Utf8CodePoints.decode(ByteBuffer.wrap(bytes), offset, limit)
        }
    }

    private static final List<List> ROWS = [
        ['one byte', [0x61, 0x62], 0, 2, packed(0x61, 1)],
        ['two bytes', [0xC3, 0xA9, 0x62], 0, 3, packed(0xE9, 2)],
        ['three bytes', [0xE2, 0x82, 0xAC, 0x62], 0, 4, packed(0x20AC, 3)],
        ['four bytes', [0xF0, 0x9F, 0x98, 0x80, 0x62], 0, 5, packed(0x1F600, 4)],
        ['a sequence that starts after the offset', [0x00, 0xC3, 0xA9], 1, 3, packed(0xE9, 2)],
        ['an empty window', [0x61], 1, 1, Utf8CodePoints.INCOMPLETE],
        ['a two byte lead cut by the limit', [0xC3, 0xA9], 0, 1, Utf8CodePoints.INCOMPLETE],
        ['a three byte sequence cut after the second byte', [0xE2, 0x82, 0xAC], 0, 2, Utf8CodePoints.INCOMPLETE],
        ['a four byte sequence cut after the third byte', [0xF0, 0x9F, 0x98, 0x80], 0, 3, Utf8CodePoints.INCOMPLETE],
        ['a continuation byte as lead', [0x80], 0, 1, Utf8CodePoints.INVALID],
        ['an overlong two byte lead', [0xC0, 0x80], 0, 2, Utf8CodePoints.INVALID],
        ['a lead above the range', [0xF5, 0x80, 0x80, 0x80], 0, 4, Utf8CodePoints.INVALID],
        ['a bad second byte', [0xE2, 0x28, 0xA1], 0, 3, Utf8CodePoints.INVALID],
        ['an encoded surrogate', [0xED, 0xA0, 0x80], 0, 3, Utf8CodePoints.INVALID],
        ['an overlong three byte form', [0xE0, 0x80, 0x80], 0, 3, Utf8CodePoints.INVALID],
        ['an overlong four byte form', [0xF0, 0x80, 0x80, 0x80], 0, 4, Utf8CodePoints.INVALID],
        ['a code point above the range', [0xF4, 0x90, 0x80, 0x80], 0, 4, Utf8CodePoints.INVALID],
        ['a bad third byte', [0xE2, 0x82, 0x28], 0, 3, Utf8CodePoints.INVALID],
        ['a bad fourth byte', [0xF0, 0x9F, 0x98, 0x28], 0, 4, Utf8CodePoints.INVALID]
    ]

    def "decode on #overload gives the packed result for #scenario"() {
        given:
        byte[] bytes = content as byte[]

        expect:
        decoded(overload, bytes, offset, limit) == expected

        where:
        [overload, row] << [Overload.values().toList(), ROWS].combinations()
        scenario = row[0]
        content = row[1]
        offset = row[2]
        limit = row[3]
        expected = row[4]
    }

    def "a packed result gives back its code point and its byte length"() {
        expect:
        verifyAll {
            Utf8CodePoints.codePoint(packed(0x1F600, 4)) == 0x1F600
            Utf8CodePoints.byteLength(packed(0x1F600, 4)) == 4
        }
    }
}
