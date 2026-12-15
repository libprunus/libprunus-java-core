package org.libprunus.json

import static org.libprunus.json.fixture.JsonWritingFixture.codePoint

import spock.lang.Specification

class ReadQuotedOriginsAlgorithmSpec extends Specification {

    private static final String EMOJI = codePoint(0x1F600)
    private static final int FULL_BUFFER_SPANS = 8

    private static int utf8Length(int codePoint) {
        codePoint < 0x80 ? 1 : codePoint < 0x800 ? 2 : codePoint < 0x10000 ? 3 : 4
    }

    private static ReadQuotedOrigins fed(String text) {
        def quotes = new ReadQuotedOrigins()
        int offset = 0
        long byteEnd = 0
        for (int codePoint : text.codePoints().toArray()) {
            byteEnd += utf8Length(codePoint)
            quotes.acceptCodePoint(codePoint, offset, byteEnd)
            offset += Character.charCount(codePoint)
        }
        quotes
    }

    def "faultAt answers only for the opening quote of the faulty string"() {
        given:
        def quotes = fed('1 "a\\ud800" "b"')

        expect:
        verifyAll {
            quotes.faultAt(2L) == new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 4L)
            quotes.faultAt(3L) == null
            quotes.faultAt(11L) == null
        }
    }

    def "faultAt answers for a string that is still open and not for another offset"() {
        given:
        def quotes = fed('"a\\udc00')

        expect:
        verifyAll {
            quotes.faultAt(0L) == new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 2L)
            quotes.faultAt(1L) == null
        }
    }

    def "faultAt of an open string without a fault is null and of the closed string too"() {
        expect:
        verifyAll {
            fed('"ab').faultAt(0L) == null
            fed('"ab"').faultAt(0L) == null
        }
    }

    def "faultAt outside any string is null even at an offset that matches the last opening quote"() {
        expect:
        fed('"ab" ').faultAt(0L) == null
    }

    def "the first recorded fault wins within one string and the second string keeps its own"() {
        given:
        def quotes = fed('"\\ud800a\\ufdd0" "\\ufffe"')

        when:
        def first = quotes.faultAt(0L)
        quotes.discardBefore(1L)
        def second = quotes.faultAt(16L)

        then:
        verifyAll {
            first == new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 1L)
            second == new ReadFault(JsonFailure.NONCHARACTER, 17L)
        }
    }

    def "a faulty string records the fault of #name at the code point's source offset"() {
        expect:
        fed(text).faultAt(0L) == expected

        where:
        name                                    | text                    || expected
        'a lone low surrogate escape'           | '"\\udc00"'             || new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 1L)
        'a lone high surrogate before a quote'  | '"\\ud800"'             || new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 1L)
        'a high surrogate before an escape'     | '"\\ud800\\n"'          || new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 1L)
        'a high surrogate before a plain char'  | '"\\ud800a"'            || new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 1L)
        'a high surrogate before another high'  | '"\\ud800\\ud801"'      || new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 1L)
        'a high surrogate before a code point above the low range' | '"\\ud800\\ue000"' || new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 1L)
        'a high surrogate before a code point below the low range' | '"\\ud800\\ud7ff"' || new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 1L)
        'a high surrogate pending across a valid escape' | '"\\ud800\\n\\udc00"' || new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 1L)
        'a fault after a space inside the string' | '" \\ud800"' || new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 2L)
        'a noncharacter escape'                 | '"\\ufffe"'             || new ReadFault(JsonFailure.NONCHARACTER, 1L)
        'a noncharacter in the FDD0 range'      | '"\\ufdd0"'             || new ReadFault(JsonFailure.NONCHARACTER, 1L)
        'a raw noncharacter'                    | '"a' + codePoint(0xFFFF) + '"' || new ReadFault(JsonFailure.NONCHARACTER, 2L)
        'a noncharacter from a surrogate pair'  | '"\\ud83f\\udffe"'      || new ReadFault(JsonFailure.NONCHARACTER, 1L)
        'a fault after a valid character'       | '"ab\\ud800"'           || new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 3L)
    }

    def "a well formed string records no fault for #name"() {
        expect:
        fed(text).faultAt(0L) == null

        where:
        name                         | text
        'a surrogate pair escape'    | '"\\ud83d\\ude00"'
        'every simple escape'        | '"\\"\\\\\\/\\b\\f\\n\\r\\t"'
        'upper and lower case hex'   | '"\\u00Aa\\u00fF\\u0030\\u0039"'
        'a raw supplementary char'   | "\"${EMOJI}\""
        'an escaped backslash then u'| '"\\\\u"'
        'a non faulty escape pair'   | '"\\ud800\\udc00"'
        'a pair ending at the last low surrogate' | '"\\ud800\\udfff"'
    }

    def "every hex digit spelling #digit keeps the string valid so that a later fault is still found"() {
        expect:
        fed("\"\\u000${digit}\\ud800\"") .faultAt(0L) == new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 7L)

        where:
        digit << ['0', '9', 'a', 'f', 'A', 'F']
    }

    def "a string that turns invalid stops recording faults for #name"() {
        expect:
        fed(text).faultAt(0L) == null

        where:
        name                              | text
        'a control character'             | '"\u0001\\ud800"'
        'an unknown escape'               | '"\\x\\ud800"'
        'a non hex digit with slash'      | '"\\u00/0\\ud800"'
        'a non hex digit with colon'      | '"\\u00:0\\ud800"'
        'a non hex digit with g'          | '"\\u00g0\\ud800"'
        'a non hex digit with G'          | '"\\u00G0\\ud800"'
        'a non hex digit with at sign'    | '"\\u00@0\\ud800"'
        'a non hex digit with backtick'   | '"\\u00`0\\ud800"'
    }

    def "a string that turns invalid after a fault keeps the fault"() {
        expect:
        fed('"\\ud800a\u0001"').faultAt(0L) == new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 1L)
    }

    def "a string closed in the invalid state does not reopen the next string's fault state"() {
        given:
        def quotes = fed('"\u0001" "\\ud800"')

        expect:
        verifyAll {
            quotes.faultAt(0L) == null
            quotes.faultAt(4L) == null
            quotes.firstFaultBefore(100L) == null
        }
    }

    def "discardBefore drops fault records whose opening quote is before the offset and keeps the rest"() {
        given:
        def quotes = fed('"\\ud800" "\\ud800" ')

        when:
        quotes.discardBefore(offset)

        then:
        quotes.@quotedFaults*.openingQuoteOffset() == kept

        where:
        offset || kept
        0L     || [0, 9]
        1L     || [9]
        9L     || [9]
        10L    || []
    }

    def "a supplementary character before a fault shifts the recorded offset by two units"() {
        expect:
        fed('"' + EMOJI + '\\ud800"').faultAt(0L) == new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 3L)
    }

    def "invalidate resolves a pending high surrogate as the first fault of an open string"() {
        given:
        def quotes = fed('"a\\ud800')

        when:
        quotes.invalidate()

        then:
        verifyAll {
            quotes.faultAt(0L) == new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 2L)
            quotes.firstFaultBefore(100L) == new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 2L)
        }
    }

    def "invalidate outside a string records nothing"() {
        given:
        def quotes = fed('"a" ')

        when:
        quotes.invalidate()

        then:
        verifyAll {
            quotes.faultAt(0L) == null
            quotes.firstFaultBefore(100L) == null
        }
    }

    def "a pending high surrogate is resolved before #name makes the string invalid so that the surrogate is the first fault"() {
        given:
        def quotes = fed(text)

        expect:
        verifyAll {
            quotes.faultAt(0L) == new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 1L)
            quotes.firstFaultBefore(100L) == new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 1L)
        }

        where:
        name                         | text
        'a raw control character'    | '"\\ud800\t'
        'an unknown escape letter'   | '"\\ud800\\x'
        'a malformed hexadecimal digit' | '"\\ud800\\u00g0'
    }

    def "a fault before a pending high surrogate stays the first fault when the string turns invalid"() {
        given:
        def quotes = fed('"\\ufdd0\\ud800\t')

        expect:
        quotes.faultAt(0L) == new ReadFault(JsonFailure.NONCHARACTER, 1L)
    }

    def "a closed string without fault leaves no fault before any offset"() {
        given:
        def quotes = fed('"ab" "cd"')

        expect:
        verifyAll {
            quotes.firstFaultBefore(100L) == null
            quotes.faultAt(0L) == null
            quotes.faultAt(5L) == null
        }
    }

    def "firstFaultBefore answers only for a fault strictly before the offset"() {
        given:
        def quotes = fed('"\\ud800"')

        expect:
        verifyAll {
            quotes.firstFaultBefore(1L) == null
            quotes.firstFaultBefore(2L) == new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 1L)
        }
    }

    def "firstFaultBefore of an open string reports its active fault"() {
        given:
        def quotes = fed('"a\\udc00')

        expect:
        verifyAll {
            quotes.firstFaultBefore(2L) == null
            quotes.firstFaultBefore(3L) == new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 2L)
        }
    }

    def "firstFaultBefore returns the earliest closed fault until it is discarded and then the next"() {
        given:
        def quotes = fed('"\\ud800" "\\ud800" ')

        when:
        def beforeDiscard = quotes.firstFaultBefore(100L)
        quotes.discardBefore(1L)
        def afterDiscard = quotes.firstFaultBefore(100L)

        then:
        verifyAll {
            beforeDiscard == new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 1L)
            afterDiscard == new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 10L)
        }
    }

    def "firstFaultBefore prefers a closed fault over the active one of a later string"() {
        given:
        def quotes = fed('"\\ud800" "\\ufdd0')

        expect:
        quotes.firstFaultBefore(100L) == new ReadFault(JsonFailure.UNPAIRED_SURROGATE, 1L)
    }

    def "clear releases the closed faults and the active fault"() {
        given:
        def quotes = fed('"\\ud800" "\\ud800')

        when:
        quotes.clear()

        then:
        verifyAll {
            quotes.@quotedFaults.isEmpty()
            quotes.@activeFault == null
            quotes.faultAt(0L) == null
            quotes.firstFaultBefore(100L) == null
        }
    }

    private static List<Boolean> decodedFlags(String text) {
        def quotes = new ReadQuotedOrigins()
        List<Boolean> flags = []
        int offset = 0
        long byteEnd = 0
        for (int codePoint : text.codePoints().toArray()) {
            byteEnd += utf8Length(codePoint)
            flags << quotes.acceptCodePoint(codePoint, offset, byteEnd)
            offset += Character.charCount(codePoint)
        }
        flags
    }

    private static void feedAscii(ReadQuotedOrigins quotes, String text, int from) {
        text.eachWithIndex { String character, int index ->
            quotes.acceptCodePoint(character.codePointAt(0), from + index, from + index + 1)
        }
    }

    def "acceptCodePoint reports true exactly for the character that completes a decoded code point of #scenario"() {
        expect:
        decodedFlags(text).findIndexValues { it } == decodedAt

        where:
        scenario                                 | text                              || decodedAt
        'a plain character'                      | '"a"'                             || [1]
        'a four digit escape'                    | '"\\u0041"'                     || [6]
        'a short escape'                         | '"\\n"'                         || [2]
        'a raw supplementary character'          | '"' + EMOJI + '"'                 || [1]
        'a valid surrogate pair of escapes'      | '"\\ud83d\\ude00"'            || [12]
        'a non hexadecimal digit'                | '"\\uZ"'                        || []
        'a surrogate pair forming a noncharacter'| '"\\ud83f\\udffe"'            || []
        'a lone high surrogate before a letter'  | '"\\ud83da"'                    || []
        'a noncharacter escape'                  | '"\\ufdd0"'                     || []
        'a raw noncharacter'                     | '"' + codePoint(0xFDD0) + '"'     || []
        'a letter after a fault'                 | '"\\ufdd0a"'                    || []
    }

    def "the recorded spans of quoted strings are read in order and consumed one at a time"() {
        given:
        def quotes = new ReadQuotedOrigins()
        feedAscii(quotes, '"ab" "c"', 0)

        when:
        def first = [quotes.firstByteStart(), quotes.firstByteEnd()]
        quotes.discardFirstSpan()
        def second = [quotes.firstByteStart(), quotes.firstByteEnd()]
        quotes.discardFirstSpan()
        quotes.firstByteStart()

        then:
        thrown(IllegalStateException)
        first == [0L, 4L]
        second == [5L, 8L]
    }

    def "#read without a recorded span is refused"() {
        given:
        def quotes = new ReadQuotedOrigins()

        when:
        quotes."$read"()

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'quoted source span is unavailable'

        where:
        read << ['firstByteStart', 'firstByteEnd', 'discardFirstSpan']
    }

    def "spans recorded after the buffer is full and the head has advanced keep their order and values"() {
        given:
        def quotes = new ReadQuotedOrigins()
        feedAscii(quotes, '"x" ' * FULL_BUFFER_SPANS, 0)
        quotes.discardFirstSpan()
        feedAscii(quotes, '"x"', FULL_BUFFER_SPANS * 4)

        when:
        def spans = []
        for (int index = 1; index <= FULL_BUFFER_SPANS; index++) {
            spans << [quotes.firstByteStart(), quotes.firstByteEnd()]
            quotes.discardFirstSpan()
        }

        then:
        verifyAll {
            spans == (1..FULL_BUFFER_SPANS).collect { [4L * it, 4L * it + 3L] }
            spans.size() == FULL_BUFFER_SPANS
        }
    }
}
