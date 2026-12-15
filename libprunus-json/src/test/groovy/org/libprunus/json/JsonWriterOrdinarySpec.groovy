package org.libprunus.json

import static org.libprunus.json.JsonToken.END_ARRAY
import static org.libprunus.json.JsonToken.END_OBJECT
import static org.libprunus.json.JsonToken.FALSE
import static org.libprunus.json.JsonToken.MEMBER_NAME
import static org.libprunus.json.JsonToken.NULL
import static org.libprunus.json.JsonToken.NUMBER
import static org.libprunus.json.JsonToken.START_ARRAY
import static org.libprunus.json.JsonToken.START_OBJECT
import static org.libprunus.json.JsonToken.STRING
import static org.libprunus.json.JsonToken.TRUE
import static org.libprunus.json.fixture.JsonWritingFixture.BACKSLASH
import static org.libprunus.json.fixture.JsonWritingFixture.array
import static org.libprunus.json.fixture.JsonWritingFixture.canonical
import static org.libprunus.json.fixture.JsonWritingFixture.codePoint
import static org.libprunus.json.fixture.JsonWritingFixture.controlCodePoints
import static org.libprunus.json.fixture.JsonWritingFixture.controlEscapes
import static org.libprunus.json.fixture.JsonWritingFixture.member
import static org.libprunus.json.fixture.JsonWritingFixture.number
import static org.libprunus.json.fixture.JsonWritingFixture.object
import static org.libprunus.json.fixture.JsonWritingFixture.sha256
import static org.libprunus.json.fixture.JsonWritingFixture.startsWith
import static org.libprunus.json.fixture.JsonWritingFixture.text
import static org.libprunus.json.fixture.JsonWritingFixture.unicodeEscape
import static org.libprunus.json.fixture.JsonWritingFixture.utf8
import static org.libprunus.json.fixture.JsonWritingFixture.writtenBytes
import static org.libprunus.json.fixture.JsonWritingFixture.writtenText

import spock.lang.Specification

class JsonWriterOrdinarySpec extends Specification {

    static final long AMPLE_BUDGET = 10_000L

    def "members are written in the order the caller emits them, not sorted"() {
        given:
        def writer = JsonWriter.ordinary(AMPLE_BUDGET, JsonOutput.bytes())

        when:
        def accepted = [
            writer.emit(START_OBJECT, null),
            writer.emit(MEMBER_NAME, 'z'),
            writer.emit(NUMBER, '1'),
            writer.emit(MEMBER_NAME, 'a'),
            writer.emit(NUMBER, '2'),
            writer.emit(END_OBJECT, null)
        ]
        def result = writer.finish()

        then:
        verifyAll {
            accepted == [true] * 6
            result instanceof JsonWriteResult.Written
            writtenText(result) == '{"z":1,"a":2}'
        }
    }

    def "every token kind is written with separators, quotes and no whitespace"() {
        given:
        def writer = JsonWriter.ordinary(AMPLE_BUDGET, JsonOutput.bytes())

        when:
        def accepted = [
            [START_OBJECT, null],
            [MEMBER_NAME, 'a'],
            [START_ARRAY, null],
            [TRUE, null],
            [FALSE, null],
            [NULL, null],
            [STRING, 's'],
            [NUMBER, '1.0e5'],
            [START_OBJECT, null],
            [END_OBJECT, null],
            [END_ARRAY, null],
            [MEMBER_NAME, 'b'],
            [START_ARRAY, null],
            [END_ARRAY, null],
            [END_OBJECT, null]
        ].collect { pair -> writer.emit(pair[0], pair[1]) }
        def result = writer.finish()

        then:
        verifyAll {
            accepted.every { it }
            accepted.size() == 15
            writtenText(result) == '{"a":[true,false,null,"s",1.0e5,{}],"b":[]}'
        }
    }

    def "a number literal chosen by the caller is written verbatim, whatever its binary64 value"() {
        given:
        def writer = JsonWriter.ordinary(AMPLE_BUDGET, JsonOutput.bytes())

        when:
        def accepted = [writer.emit(START_ARRAY, null), writer.emit(NUMBER, literal), writer.emit(END_ARRAY, null)]
        def result = writer.finish()

        then:
        verifyAll {
            accepted == [true, true, true]
            writtenText(result) == '[' + literal + ']'
        }

        where:
        literal << ['1.0', '-0', '1E+2', '1e9999999999', '0.10', '12345678901234567890123']
    }

    def "a name and a string value use the canonical escapes for control characters"() {
        given:
        def character = codePoint(controlCodePoint)
        def writer = JsonWriter.ordinary(AMPLE_BUDGET, JsonOutput.bytes())

        when:
        writer.emit(START_OBJECT, null)
        writer.emit(MEMBER_NAME, character)
        writer.emit(STRING, character)
        writer.emit(END_OBJECT, null)
        def result = writer.finish()

        then:
        writtenText(result) == '{"' + escape + '":"' + escape + '"}'

        where:
        controlCodePoint << controlCodePoints()
        escape << controlEscapes()
    }

    def "a quote, a backslash and U+0000 inside text are escaped and neighbouring text is kept"() {
        given:
        def writer = JsonWriter.ordinary(AMPLE_BUDGET, JsonOutput.bytes())

        when:
        writer.emit(START_ARRAY, null)
        writer.emit(STRING, 'a"b' + BACKSLASH + 'c' + codePoint(0) + 'd')
        writer.emit(END_ARRAY, null)

        then:
        writtenText(writer.finish()) == '["a' + BACKSLASH + '"b' + BACKSLASH + BACKSLASH + 'c' + unicodeEscape(0) + 'd"]'
    }

    def "a root scalar is written and finished"() {
        given:
        def writer = JsonWriter.ordinary(AMPLE_BUDGET, JsonOutput.bytes())

        when:
        def accepted = writer.emit(token, payload)
        def result = writer.finish()

        then:
        verifyAll {
            accepted
            writtenText(result) == expected
        }

        where:
        token  | payload || expected
        STRING | 'x'     || '"x"'
        NUMBER | '7'     || '7'
        TRUE   | null    || 'true'
        FALSE  | null    || 'false'
        NULL   | null    || 'null'
    }

    def "an ordinary write in an already sorted layout produces the same bytes as the canonical write"() {
        given:
        def root = object(
                member('a', array(number('1'), text('x' + codePoint(10)))),
                member('b', object(member('c', JsonNull.NULL), member('d', JsonBoolean.TRUE))))
        def writer = JsonWriter.ordinary(AMPLE_BUDGET, JsonOutput.bytes())

        when:
        writer.emit(START_OBJECT, null)
        writer.emit(MEMBER_NAME, 'a')
        writer.emit(START_ARRAY, null)
        writer.emit(NUMBER, '1')
        writer.emit(STRING, 'x' + codePoint(10))
        writer.emit(END_ARRAY, null)
        writer.emit(MEMBER_NAME, 'b')
        writer.emit(START_OBJECT, null)
        writer.emit(MEMBER_NAME, 'c')
        writer.emit(NULL, null)
        writer.emit(MEMBER_NAME, 'd')
        writer.emit(TRUE, null)
        writer.emit(END_OBJECT, null)
        writer.emit(END_OBJECT, null)

        then:
        writtenBytes(writer.finish()) == writtenBytes(canonical(root))
    }

    def "an ordinary write to a digest-only output returns Digested and the digest of the written bytes"() {
        given:
        def digestSink = Sha256Sink.open()
        def writer = JsonWriter.ordinary(AMPLE_BUDGET, JsonOutput.digestOnly(digestSink))

        when:
        writer.emit(START_ARRAY, null)
        writer.emit(STRING, 'é' + codePoint(0x1F600))
        writer.emit(END_ARRAY, null)
        def result = writer.finish()

        then:
        verifyAll {
            result == new JsonWriteResult.Digested()
            digestSink.finish().toArray() == sha256(utf8('["é' + codePoint(0x1F600) + '"]'))
        }
    }

    def "the first emit that does not fit returns false, later emits return false and nothing more reaches the sinks"() {
        given:
        def journal = []
        def bytesSink = new RecordingByteSink(journal)
        def digestSink = new RecordingUtf8Sink(journal, 'digest')
        def writer = JsonWriter.ordinary(8L, JsonOutput.withBytesAndDigestSink(bytesSink, digestSink))

        when:
        def accepted = [
            writer.emit(START_ARRAY, null),
            writer.emit(STRING, 'ab'),
            writer.emit(STRING, 'cd')
        ]
        def eventsAtRefusal = journal.size()
        def later = [writer.emit(STRING, 'e'), writer.emit(END_ARRAY, null)]
        def result = writer.finish()
        def received = bytesSink.received()

        then:
        verifyAll {
            accepted == [true, true, false]
            later == [false, false]
            journal.size() == eventsAtRefusal
            result == new JsonWriteResult.Rejected(JsonWriteResult.Kind.TEXT_LENGTH)
            startsWith(utf8('["ab","cd"]'), received)
            received == utf8('["ab","')
            digestSink.received() == received
            bytesSink.sealCalls == 0
        }
    }

    def "writing exactly up to the budget succeeds"() {
        given:
        def writer = JsonWriter.ordinary(11L, JsonOutput.bytes())

        when:
        def accepted = [
            writer.emit(START_ARRAY, null),
            writer.emit(STRING, 'ab'),
            writer.emit(STRING, 'cd'),
            writer.emit(END_ARRAY, null)
        ]
        def result = writer.finish()

        then:
        verifyAll {
            accepted == [true, true, true, true]
            writtenText(result) == '["ab","cd"]'
        }
    }

    def "a token out of sequence of kind #scenario throws IllegalStateException with its message and writes nothing more"() {
        given:
        def journal = []
        def bytesSink = new RecordingByteSink(journal)
        def writer = JsonWriter.ordinary(AMPLE_BUDGET, JsonOutput.withBytes(bytesSink))
        tokens.take(tokens.size() - 1).each { writer.emit(it[0], it[1]) }
        def eventsBefore = journal.size()
        def receivedBefore = bytesSink.received()

        when:
        def last = tokens.last()
        writer.emit(last[0], last[1])

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == message
            journal.size() == eventsBefore
            bytesSink.received() == receivedBefore
            bytesSink.sealCalls == 0
        }

        where:
        scenario                     | tokens                                                                   || message
        'first end object'           | [[END_OBJECT, null]]                                                     || 'container closer is out of sequence'
        'string without name'        | [[START_OBJECT, null], [STRING, 'x']]                                    || 'member name is required'
        'name inside array'          | [[START_ARRAY, null], [MEMBER_NAME, 'a']]                                || 'member name is out of sequence'
        'missing value'              | [[START_OBJECT, null], [MEMBER_NAME, 'a'], [END_OBJECT, null]]           || 'container closer is out of sequence'
        'array closed by object end' | [[START_ARRAY, null], [END_OBJECT, null]]                                || 'container closer is out of sequence'
        'two names in a row'         | [[START_OBJECT, null], [MEMBER_NAME, 'a'], [MEMBER_NAME, 'b']]           || 'member name is out of sequence'
        'second root'                | [[TRUE, null], [TRUE, null]]                                             || 'document already has a root value'
    }

    def "a payload that does not match its token of kind #scenario throws IllegalArgumentException and writes nothing more"() {
        given:
        def journal = []
        def bytesSink = new RecordingByteSink(journal)
        def writer = JsonWriter.ordinary(AMPLE_BUDGET, JsonOutput.withBytes(bytesSink))
        tokens.take(tokens.size() - 1).each { writer.emit(it[0], it[1]) }
        def eventsBefore = journal.size()
        def receivedBefore = bytesSink.received()

        when:
        def last = tokens.last()
        writer.emit(last[0], last[1])

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == message
            journal.size() == eventsBefore
            bytesSink.received() == receivedBefore
            bytesSink.sealCalls == 0
        }

        where:
        scenario              | tokens                                          || message
        'string without text' | [[STRING, null]]                                || 'token and text do not match'
        'number without text' | [[NUMBER, null]]                                || 'token and text do not match'
        'name without text'   | [[START_OBJECT, null], [MEMBER_NAME, null]]     || 'token and text do not match'
        'literal with text'   | [[TRUE, 'x']]                                   || 'token and text do not match'
        'opener with text'    | [[START_ARRAY, 'x']]                            || 'token and text do not match'
        'array end with text' | [[START_ARRAY, null], [END_ARRAY, 'x']]         || 'token and text do not match'
    }

    def "an ordinary number literal of kind #scenario throws IllegalArgumentException and writes nothing more"() {
        given:
        def bytesSink = new RecordingByteSink([])
        def writer = JsonWriter.ordinary(AMPLE_BUDGET, JsonOutput.withBytes(bytesSink))
        writer.emit(START_ARRAY, null)
        def receivedBefore = bytesSink.received()

        when:
        writer.emit(NUMBER, literal)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'invalid JSON number literal'
            bytesSink.received() == receivedBefore
            bytesSink.sealCalls == 0
        }

        where:
        scenario                 | literal
        'an empty literal'       | ''
        'a leading zero'         | '01'
        'a leading plus sign'    | '+1'
        'a bare minus sign'      | '-'
        'a trailing dot'         | '1.'
        'a leading dot'          | '.5'
        'a dangling exponent'    | '1e'
        'a hexadecimal literal'  | '0x10'
        'a not-a-number literal' | 'NaN'
        'an infinity literal'    | 'Infinity'
        'a trailing space'       | '1 '
    }

    def "after a refused number literal the same position still accepts a valid number"() {
        given:
        def writer = JsonWriter.ordinary(AMPLE_BUDGET, JsonOutput.bytes())
        writer.emit(START_ARRAY, null)
        try {
            writer.emit(NUMBER, '01')
        } catch (IllegalArgumentException ignored) {
        }

        when:
        def accepted = [writer.emit(NUMBER, '1'), writer.emit(END_ARRAY, null)]
        def result = writer.finish()

        then:
        verifyAll {
            accepted == [true, true]
            writtenText(result) == '[1]'
        }
    }

    def "an ordinary emit of #scenario throws IllegalArgumentException and writes nothing more"() {
        given:
        def journal = []
        def bytesSink = new RecordingByteSink(journal)
        def digestSink = new RecordingUtf8Sink(journal, 'digest')
        def writer = JsonWriter.ordinary(AMPLE_BUDGET, JsonOutput.withBytesAndDigestSink(bytesSink, digestSink))
        writer.emit(START_OBJECT, null)
        if (token == STRING) {
            writer.emit(MEMBER_NAME, 'k')
        }
        def eventsBefore = journal.size()
        def receivedBefore = bytesSink.received()

        when:
        writer.emit(token, 'a' + badText + 'b')

        then:
        thrown(IllegalArgumentException)
        journal.size() == eventsBefore
        bytesSink.received() == receivedBefore
        digestSink.received() == receivedBefore

        where:
        scenario                  | token       | badText
        'lone high in a name'     | MEMBER_NAME | codePoint(0xD83D)
        'lone low in a name'      | MEMBER_NAME | codePoint(0xDE00)
        'noncharacter in a name'  | MEMBER_NAME | codePoint(0xFFFF)
        'noncharacter U+FDD0'     | MEMBER_NAME | codePoint(0xFDD0)
        'lone high in a value'    | STRING      | codePoint(0xD83D)
        'lone low in a value'     | STRING      | codePoint(0xDE00)
        'noncharacter in a value' | STRING      | codePoint(0x10FFFF)
    }
}
