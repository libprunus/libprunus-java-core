package org.libprunus.core.text

import spock.lang.Specification

class Utf8Spec extends Specification {
    private static final String MIXED_WIDTH_TEXT = 'aé€😀'
    private static final int MIXED_WIDTH_BYTES = 10
    private static final String SUPPLEMENTARY_CHARACTER = '🪁'
    private static final int SUPPLEMENTARY_BYTES = 4
    private static final String MIXED_WITH_ASCII_SUFFIX = 'aé東' + SUPPLEMENTARY_CHARACTER + 'z'
    private static final int MIXED_WITH_ASCII_SUFFIX_BYTES = 11
    private static final String PREVIOUS_TEXT = 'seed'
    private static final int PREVIOUS_BYTES = PREVIOUS_TEXT.length()
    private static final String HIGH_SURROGATE = String.valueOf((char) 0xD800)
    private static final String LOW_SURROGATE = String.valueOf((char) 0xDC00)
    private static final String HIGH_PAIR_UNIT = String.valueOf((char) 0xD83D)
    private static final String LOW_PAIR_UNIT = String.valueOf((char) 0xDE00)

    def "width returns a byte count of #expectedBytes for scalar #scalar"() {
        when:
        int bytes = Utf8.width(scalar)

        then:
        bytes == expectedBytes

        where:
        scalar   || expectedBytes
        0x0000   || 1
        0x007F   || 1
        0x0080   || 2
        0x07FF   || 2
        0x0800   || 3
        0xD7FF   || 3
        0xE000   || 3
        0xFFFF   || 3
        0x10000  || 4
        0x10FFFF || 4
    }

    def "measureWithin returns the supplied result for #scenario with byte count #expectedBytes within budget #maximumBytes"() {
        given:
        def measured = new Utf8.Measured()

        when:
        def result = Utf8.measureWithin(input, maximumBytes, measured)

        then:
        verifyAll {
            result.is(measured)
            measured.bytes() == expectedBytes
        }

        where:
        scenario                     | input                       | maximumBytes                  || expectedBytes
        'empty text'                 | ''                          | 0                             || 0
        'the last one-byte unit'     | String.valueOf((char) 0x7F) | 1                             || 1
        'the first two-byte unit'    | String.valueOf((char) 0x80) | 2                             || 2
        'the last two-byte unit'     | '߿'                         | 2                             || 2
        'the first three-byte unit'  | 'ࠀ'                         | 3                             || 3
        'a valid surrogate pair'     | SUPPLEMENTARY_CHARACTER     | SUPPLEMENTARY_BYTES           || SUPPLEMENTARY_BYTES
        'mixed-width text'           | MIXED_WIDTH_TEXT            | MIXED_WIDTH_BYTES             || MIXED_WIDTH_BYTES
        'mixed-width text'           | MIXED_WIDTH_TEXT            | MIXED_WIDTH_BYTES + 1         || MIXED_WIDTH_BYTES
        'mixed text ending in ASCII' | MIXED_WITH_ASCII_SUFFIX     | MIXED_WITH_ASCII_SUFFIX_BYTES || MIXED_WITH_ASCII_SUFFIX_BYTES
    }

    def "measureWithin refuses even empty text under a negative budget and preserves the previous byte count"() {
        given:
        def measured = previousMeasurement()
        int negativeBudget = -1

        when:
        def result = Utf8.measureWithin('', negativeBudget, measured)

        then:
        verifyAll {
            result == Utf8.Refused.BYTE_LIMIT_EXCEEDED
            measured.bytes() == PREVIOUS_BYTES
        }
    }

    def "measureWithin refuses valid text beyond a #maximumBytes byte budget and preserves the previous byte count"() {
        given:
        def measured = previousMeasurement()

        when:
        def result = Utf8.measureWithin(input, maximumBytes, measured)

        then:
        verifyAll {
            result == Utf8.Refused.BYTE_LIMIT_EXCEEDED
            measured.bytes() == PREVIOUS_BYTES
        }

        where:
        input                   | maximumBytes
        MIXED_WIDTH_TEXT        | 0
        MIXED_WIDTH_TEXT        | MIXED_WIDTH_BYTES - 1
        MIXED_WITH_ASCII_SUFFIX | MIXED_WITH_ASCII_SUFFIX_BYTES - 1
        SUPPLEMENTARY_CHARACTER | SUPPLEMENTARY_BYTES - 1
    }

    def "measureWithin refuses #shape as malformed within an ample budget and preserves the previous byte count"() {
        given:
        def measured = previousMeasurement()

        when:
        def result = Utf8.measureWithin(input, maximumBytes, measured)

        then:
        verifyAll {
            result == Utf8.Refused.MALFORMED_UTF16
            measured.bytes() == PREVIOUS_BYTES
        }

        where:
        shape                                        | input                          | maximumBytes
        'an isolated high surrogate'                 | 'a' + HIGH_SURROGATE + 'b'     | MIXED_WIDTH_BYTES
        'an isolated low surrogate'                  | 'a' + LOW_SURROGATE + 'b'      | MIXED_WIDTH_BYTES
        'a reversed pair'                            | LOW_SURROGATE + HIGH_SURROGATE | MIXED_WIDTH_BYTES
        'a lone high surrogate'                      | HIGH_SURROGATE                 | SUPPLEMENTARY_BYTES
        'a lone low surrogate'                       | LOW_SURROGATE                  | SUPPLEMENTARY_BYTES
        'a leading high surrogate before a BMP unit' | HIGH_SURROGATE + 'm'           | SUPPLEMENTARY_BYTES
    }

    def "a counter spends #scenario across fragments and reports #expectedBytes bytes ending on a scalar"() {
        given:
        def counter = new Utf8.Counter(maximumBytes)

        when:
        def refusals = fragments.collect { counter.spend(it, 0, it.length()) }

        then:
        verifyAll {
            refusals.every { it == null }
            counter.bytes() == expectedBytes
            counter.endsOnScalar()
        }

        where:
        scenario                          | fragments                                        | maximumBytes || expectedBytes
        'mixed widths in one fragment'    | [MIXED_WIDTH_TEXT]                               | MIXED_WIDTH_BYTES || MIXED_WIDTH_BYTES
        'a pair split between fragments'  | ['a' + HIGH_PAIR_UNIT, LOW_PAIR_UNIT + 'b']      | 6 || 6
        'no fragment at all'              | []                                               | 0 || 0
    }

    def "a counter refuses #scenario with #expected and counts nothing for the refused scalar"() {
        given:
        def counter = new Utf8.Counter(maximumBytes)

        when:
        def refusal = null
        for (fragment in fragments) {
            refusal = counter.spend(fragment, 0, fragment.length())
            if (refusal != null) break
        }

        then:
        verifyAll {
            refusal == expected
            counter.bytes() == expectedBytes
        }

        where:
        scenario                               | fragments                                  | maximumBytes || expected                          | expectedBytes
        'an isolated low surrogate'            | ['a' + LOW_SURROGATE]                      | 8            || Utf8.Refused.MALFORMED_UTF16       | 1
        'a high surrogate before a BMP unit'   | [HIGH_SURROGATE + 'm']                     | 8            || Utf8.Refused.MALFORMED_UTF16       | 0
        'a high surrogate before another one'  | [HIGH_SURROGATE, HIGH_SURROGATE]           | 8            || Utf8.Refused.MALFORMED_UTF16       | 0
        'a pair that exceeds the budget'       | [HIGH_PAIR_UNIT, LOW_PAIR_UNIT]            | 3            || Utf8.Refused.BYTE_LIMIT_EXCEEDED   | 0
        'the first scalar beyond the budget'   | ['ab' + MIXED_WIDTH_TEXT]                  | 3            || Utf8.Refused.BYTE_LIMIT_EXCEEDED   | 3
    }

    def "a counter that ends after a high surrogate does not end on a scalar"() {
        given:
        def counter = new Utf8.Counter(SUPPLEMENTARY_BYTES)

        when:
        def refusal = counter.spend(HIGH_PAIR_UNIT, 0, 1)

        then:
        verifyAll {
            refusal == null
            counter.bytes() == 0
            !counter.endsOnScalar()
        }
    }

    def "a counter spends only the requested range of a fragment"() {
        given:
        def counter = new Utf8.Counter(MIXED_WIDTH_BYTES)

        when:
        def refusal = counter.spend('x' + MIXED_WIDTH_TEXT + 'y', 1, 1 + MIXED_WIDTH_TEXT.length())

        then:
        verifyAll {
            refusal == null
            counter.bytes() == MIXED_WIDTH_BYTES
        }
    }

    def "lenientBytes counts #scenario as #expectedBytes bytes"() {
        when:
        int bytes = Utf8.lenientBytes(text, start, end)

        then:
        bytes == expectedBytes

        where:
        scenario                                    | text                                   | start | end || expectedBytes
        'mixed widths'                              | MIXED_WIDTH_TEXT                       | 0     | MIXED_WIDTH_TEXT.length() || MIXED_WIDTH_BYTES
        'an isolated high surrogate as three'       | 'a' + HIGH_SURROGATE + 'b'             | 0     | 3     || 5
        'an isolated low surrogate as three'        | LOW_SURROGATE                          | 0     | 1     || 3
        'a reversed pair as two isolated units'     | LOW_SURROGATE + HIGH_SURROGATE         | 0     | 2     || 6
        'a pair inside the range as four'           | HIGH_PAIR_UNIT + LOW_PAIR_UNIT         | 0     | 2     || 4
        'a pair cut by the end of the range'        | HIGH_PAIR_UNIT + LOW_PAIR_UNIT         | 0     | 1     || 3
        'a range that starts on the low half'       | HIGH_PAIR_UNIT + LOW_PAIR_UNIT         | 1     | 2     || 3
        'an empty range'                            | MIXED_WIDTH_TEXT                       | 2     | 2     || 0
    }

    private static Utf8.Measured previousMeasurement() {
        def measured = new Utf8.Measured()
        Utf8.measureWithin(PREVIOUS_TEXT, PREVIOUS_BYTES, measured)
        measured
    }
}
