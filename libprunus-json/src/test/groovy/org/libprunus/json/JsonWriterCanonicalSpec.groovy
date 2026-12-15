package org.libprunus.json

import static org.libprunus.json.fixture.JsonWritingFixture.BACKSLASH
import static org.libprunus.json.fixture.JsonWritingFixture.array
import static org.libprunus.json.fixture.JsonWritingFixture.canonical
import static org.libprunus.json.fixture.JsonWritingFixture.canonicalText
import static org.libprunus.json.fixture.JsonWritingFixture.codePoint
import static org.libprunus.json.fixture.JsonWritingFixture.controlCodePoints
import static org.libprunus.json.fixture.JsonWritingFixture.controlEscapes
import static org.libprunus.json.fixture.JsonWritingFixture.member
import static org.libprunus.json.fixture.JsonWritingFixture.number
import static org.libprunus.json.fixture.JsonWritingFixture.object
import static org.libprunus.json.fixture.JsonWritingFixture.text
import static org.libprunus.json.fixture.JsonWritingFixture.unicodeEscape
import static org.libprunus.json.fixture.JsonWritingFixture.utf8
import static org.libprunus.json.fixture.JsonWritingFixture.writtenBytes

import spock.lang.Specification

class JsonWriterCanonicalSpec extends Specification {

    static final int ASCII_RUN_LENGTH = 37
    static final int FOUR_BYTE_RUN_LENGTH = 11
    static final int LONG_RUN_LENGTH = 100_000

    def "the RFC 8785 sample object is written with sorted keys, canonical numbers and canonical string escapes"() {
        given:
        def sampleString = '€$' + codePoint(0x0F) + codePoint(0x0A) + 'A\'B"' + BACKSLASH + BACKSLASH + '"/'
        def root = object(
                member('string', text(sampleString)),
                member(
                'numbers',
                array(
                number('333333333.33333329'),
                number('1E30'),
                number('4.50'),
                number('2e-3'),
                number('0.000000000000000000000000001'))),
                member('literals', array(JsonNull.NULL, JsonBoolean.TRUE, JsonBoolean.FALSE)))
        def expectedString = '"€$' + unicodeEscape(0x0F) + BACKSLASH + 'nA\'B' + BACKSLASH + '"' + BACKSLASH + BACKSLASH +
                BACKSLASH + BACKSLASH + BACKSLASH + '"/"'

        when:
        def result = canonical(root)

        then:
        result instanceof JsonWriteResult.Written
        new String(writtenBytes(result), 'UTF-8') ==
                '{"literals":[null,true,false],"numbers":[333333333.3333333,1e+30,4.5,0.002,1e-27],"string":' +
                expectedString + '}'
    }

    def "the RFC 8785 sorting sample orders keys by unsigned UTF-16 code units"() {
        given:
        def root = object(
                member(codePoint(0x20AC), text('Euro Sign')),
                member(codePoint(0x0D), text('Carriage Return')),
                member(codePoint(0xFB33), text('Hebrew Letter Dalet With Dagesh')),
                member('1', text('One')),
                member(codePoint(0x1F600), text('Emoji: Grinning Face')),
                member(codePoint(0x80), text('Control')),
                member(codePoint(0xF6), text('Latin Small Letter O With Diaeresis')))

        when:
        def written = canonicalText(root)

        then:
        written ==
                '{"' + BACKSLASH + 'r":"Carriage Return","1":"One","' + codePoint(0x80) + '":"Control","' +
                codePoint(0xF6) + '":"Latin Small Letter O With Diaeresis","' + codePoint(0x20AC) +
                '":"Euro Sign","' + codePoint(0x1F600) + '":"Emoji: Grinning Face","' + codePoint(0xFB33) +
                '":"Hebrew Letter Dalet With Dagesh"}'
    }

    def "a supplementary-plane key sorts before U+E000 and a key beyond it, unlike code point order"() {
        given:
        def root = object(
                member(codePoint(0xFB33), number('4')),
                member(codePoint(0xE000), number('3')),
                member(codePoint(0x10000), number('2')),
                member('z', number('1')))

        when:
        def written = canonicalText(root)

        then:
        written ==
                '{"z":1,"' + codePoint(0x10000) + '":2,"' + codePoint(0xE000) + '":3,"' + codePoint(0xFB33) + '":4}'
    }

    def "a key that is a prefix of another sorts first and the empty key sorts before all"() {
        given:
        def root = object(member('ab', number('3')), member('a', number('2')), member('', number('1')))

        expect:
        canonicalText(root) == '{"":1,"a":2,"ab":3}'
    }

    def "nested objects and objects inside arrays are sorted while array order is kept"() {
        given:
        def root = object(
                member(
                'b',
                array(object(member('d', number('1')), member('c', number('2'))), number('3'), text('x'), number('0'))),
                member('a', object(member('z', JsonNull.NULL), member('y', JsonBoolean.TRUE))))

        expect:
        canonicalText(root) == '{"a":{"y":true,"z":null},"b":[{"c":2,"d":1},3,"x",0]}'
    }

    def "an array keeps the order of its elements for numbers that sort differently"() {
        expect:
        canonicalText(array(number('3'), number('1'), number('2'), text('b'), text('a'))) == '[3,1,2,"b","a"]'
    }

    def "a control character in a value and in a key is written as its canonical escape"() {
        given:
        def character = codePoint(controlCodePoint)
        def root = object(member(character, text(character)))

        when:
        def written = canonicalText(root)

        then:
        written == '{"' + escape + '":"' + escape + '"}'

        where:
        controlCodePoint << controlCodePoints()
        escape << controlEscapes()
    }

    def "a quote and a backslash are written with short escapes in a key and in a value"() {
        given:
        def root = object(member(character, text(character)))

        expect:
        canonicalText(root) == '{"' + escape + '":"' + escape + '"}'

        where:
        character | escape
        '"'       | BACKSLASH + '"'
        BACKSLASH | BACKSLASH + BACKSLASH
    }

    def "a character that needs no escape is written as its own UTF-8 bytes in a key and in a value"() {
        given:
        def character = codePoint(unescapedCodePoint)
        def root = object(member(character, text(character)))

        when:
        def result = canonical(root)

        then:
        writtenBytes(result) == utf8('{"' + character + '":"' + character + '"}')

        where:
        unescapedCodePoint << [0x2F, 0x7F, 0x80, 0xF6, 0x2028, 0xFEFF, 0xE000, 0x10000, 0x10FFFD]
    }

    def "U+0000 in a key and in a value is written as a lowercase unicode escape for #scenario"() {
        given:
        def root = object(member(keyText, text(valueText)))

        expect:
        canonicalText(root) == '{"' + expectedKey + '":"' + expectedValue + '"}'

        where:
        scenario   | keyText                  | valueText                | expectedKey                  | expectedValue
        'alone'    | codePoint(0)             | codePoint(0)             | unicodeEscape(0)             | unicodeEscape(0)
        'between'  | 'a' + codePoint(0) + 'b' | 'a' + codePoint(0) + 'b' | 'a' + unicodeEscape(0) + 'b' | 'a' + unicodeEscape(0) + 'b'
        'adjacent' | codePoint(0) * 2         | codePoint(0) * 2         | unicodeEscape(0) * 2         | unicodeEscape(0) * 2
    }

    def "a root value of #scenario is written without whitespace"() {
        expect:
        canonicalText(root) == expected

        where:
        scenario        | root                     || expected
        'null'          | JsonNull.NULL            || 'null'
        'true'          | JsonBoolean.TRUE         || 'true'
        'false'         | JsonBoolean.FALSE        || 'false'
        'negative zero' | number('-0')             || '0'
        'decimal one'   | number('1.0')            || '1'
        'string'        | text('x')                || '"x"'
        'empty object'  | object()                 || '{}'
        'empty array'   | array()                  || '[]'
        'nested empty'  | array(array(), object()) || '[[],{}]'
    }

    def "the output carries no byte order mark"() {
        when:
        def bytes = writtenBytes(canonical(array(text('a'))))

        then:
        bytes == utf8('["a"]')
        bytes[0] == (byte) 0x5B
    }

    def "a subtree shared at two places is written at each logical occurrence"() {
        given:
        def shared = object(member('k', number('1')))

        expect:
        canonicalText(array(shared, shared)) == '[{"k":1},{"k":1}]'
    }

    def "a number that rounds to a binary64 value is written in its shortest canonical form"() {
        expect:
        canonicalText(array(number('-0'), number('1e0'), number('1E+2'), number('1e-7'), number('0.0000010'))) ==
                '[0,1,100,1e-7,0.000001]'
    }

    def "a number outside binary64 range of kind #scenario returns NUMBER_OUT_OF_RANGE and commits no separator, quote or digit of it and nothing after it"() {
        given:
        def journal = []
        def bytesSink = new RecordingByteSink(journal)
        def digestSink = new RecordingUtf8Sink(journal, 'digest')
        def output = JsonOutput.withBytesAndDigestSink(bytesSink, digestSink)
        def root = array(number('1'), number(literal), text('after'))

        when:
        def result = JsonWriter.canonical(root, 1_000L, output)

        then:
        verifyAll {
            result == new JsonWriteResult.Rejected(JsonWriteResult.Kind.NUMBER_OUT_OF_RANGE)
            bytesSink.received() == utf8('[1')
            digestSink.received() == utf8('[1')
            bytesSink.sealCalls == 0
        }

        where:
        scenario              | literal
        'huge exponent'       | '1e9999999999'
        'negative overflow'   | '-1e400'
        'just above midpoint' | '1.7976931348623159e308'
        'many digits'         | '1' + '0' * 400
    }

    def "a canonical write of #scenario throws IllegalArgumentException and commits to neither sink the fragment that holds it or anything after it"() {
        given:
        def journal = []
        def bytesSink = new RecordingByteSink(journal)
        def digestSink = new RecordingUtf8Sink(journal, 'digest')
        def output = JsonOutput.withBytesAndDigestSink(bytesSink, digestSink)

        when:
        JsonWriter.canonical(root, 1_000L, output)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == message
            bytesSink.received() == utf8(committed)
            digestSink.received() == utf8(committed)
            bytesSink.sealCalls == 0
        }

        where:
        scenario                                    | root                                                                                     || committed         | message
        'a lone high surrogate opening a run'       | array(text('a'), text(codePoint(0xD83D) + 'b'), text('after'))                           || '["a","'         | 'quoted text contains an invalid I-JSON character'
        'a lone low surrogate after valid text'     | array(text('a'), text('bc' + codePoint(0xDE00)), text('after'))                          || '["a","'         | 'quoted text contains an invalid I-JSON character'
        'a noncharacter in a value'                 | array(text('a'), text('b' + codePoint(0xFFFF)), text('after'))                           || '["a","'         | 'quoted text contains an invalid I-JSON character'
        'a noncharacter from the last plane'        | array(text('a'), text('b' + codePoint(0x10FFFF)), text('after'))                         || '["a","'         | 'quoted text contains an invalid I-JSON character'
        'a noncharacter U+FDD0'                     | array(text('a'), text(codePoint(0xFDD0)), text('after'))                                 || '["a","'         | 'quoted text contains an invalid I-JSON character'
        'a fault after a committed escape'          | array(text('a' + codePoint(10) + 'b' + codePoint(0xD800)), text('after'))                || '["a' + BACKSLASH + 'n' | 'quoted text contains an invalid I-JSON character'
        'a lone surrogate in a member name'         | object(member('a', number('1')), member('b' + codePoint(0xD800), number('2')))           || '{"a":1,"'      | 'quoted text contains an invalid I-JSON character'
        'a noncharacter in a member name'           | object(member('a', number('1')), member('b' + codePoint(0xFFFE), number('2')))           || '{"a":1,"'      | 'quoted text contains an invalid I-JSON character'
        'two equal member names'                    | object(member('a', number('1')), member('b', number('2')), member('a', number('3')))     || '{"a":1'         | 'duplicate JSON member name'
        'two equal names among many'                | object(member('c', number('1')), member('a', number('2')), member('b', number('3')), member('a', number('4')), member('d', number('5'))) || '{"a":2' | 'duplicate JSON member name'
        'two equal names in a nested object'        | array(object(member('k', number('1')), member('k', number('2'))), number('3'))           || '[{"k":1'       | 'duplicate JSON member name'
    }

    def "a digest-only output also returns NUMBER_OUT_OF_RANGE for an out-of-range number"() {
        when:
        def result = JsonWriter.canonical(array(number('1e9999999999')), 1_000L, JsonOutput.digestOnly(Sha256Sink.open()))

        then:
        result == new JsonWriteResult.Rejected(JsonWriteResult.Kind.NUMBER_OUT_OF_RANGE)
    }

    def "each non-empty unescaped interval of a value is committed once, observed as exactly one write slice per interval, with adjacent escapes producing no empty interval"() {
        given:
        def firstRun = 'a' * ASCII_RUN_LENGTH
        def secondRun = codePoint(0x1F600) * FOUR_BYTE_RUN_LENGTH
        def thirdRun = 'z' * 53
        def content = firstRun + codePoint(10) + codePoint(10) + secondRun + codePoint(9) + thirdRun
        def journal = []
        def bytesSink = new RecordingByteSink(journal)

        when:
        JsonWriter.canonical(array(text(content)), 10_000L, JsonOutput.withBytes(bytesSink))

        then:
        verifyAll {
            bytesSink.sliceLengths().count(ASCII_RUN_LENGTH) == 1
            bytesSink.sliceLengths().count(FOUR_BYTE_RUN_LENGTH * 4) == 1
            bytesSink.sliceLengths().count(53) == 1
            bytesSink.sliceLengths().count(0) == 0
            bytesSink.received() ==
                    utf8('["' + firstRun + BACKSLASH + 'n' + BACKSLASH + 'n' + secondRun + BACKSLASH + 't' + thirdRun + '"]')
        }
    }

    def "each non-empty unescaped interval of a key is committed once, observed as exactly one write slice per interval, like a value"() {
        given:
        def firstRun = 'a' * ASCII_RUN_LENGTH
        def secondRun = codePoint(0x1F600) * FOUR_BYTE_RUN_LENGTH
        def thirdRun = 'z' * 53
        def content = firstRun + codePoint(10) + codePoint(10) + secondRun + codePoint(9) + thirdRun
        def bytesSink = new RecordingByteSink([])

        when:
        JsonWriter.canonical(object(member(content, number('1'))), 10_000L, JsonOutput.withBytes(bytesSink))

        then:
        verifyAll {
            bytesSink.sliceLengths().count(ASCII_RUN_LENGTH) == 1
            bytesSink.sliceLengths().count(FOUR_BYTE_RUN_LENGTH * 4) == 1
            bytesSink.sliceLengths().count(53) == 1
            bytesSink.sliceLengths().count(0) == 0
            bytesSink.received() ==
                    utf8('{"' + firstRun + BACKSLASH + 'n' + BACKSLASH + 'n' + secondRun + BACKSLASH + 't' + thirdRun + '":1}')
        }
    }

    def "a long unescaped run is delivered in order whatever slices it is split into"() {
        given:
        def run = 'x'.repeat(LONG_RUN_LENGTH - 1) + 'y'
        def bytesSink = new RecordingByteSink([])

        when:
        JsonWriter.canonical(array(text(run)), 200_000L, JsonOutput.withBytes(bytesSink))

        then:
        verifyAll {
            bytesSink.sliceLengths().sum() == LONG_RUN_LENGTH + 4
            bytesSink.received() == utf8('["' + run + '"]')
        }
    }
}
