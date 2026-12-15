package org.libprunus.json

import static org.libprunus.json.fixture.JsonCharacterFaults.escapeOf
import static org.libprunus.json.fixture.JsonCharacterFaults.unsigned
import static org.libprunus.json.fixture.JsonReaderFixture.ROOMY
import static org.libprunus.json.fixture.JsonReaderFixture.bytesOf
import static org.libprunus.json.fixture.JsonReaderFixture.concat
import static org.libprunus.json.fixture.JsonReaderFixture.drain
import static org.libprunus.json.fixture.JsonReaderFixture.open
import static org.libprunus.json.fixture.JsonReaderFixture.rejection
import static org.libprunus.json.fixture.JsonReaderFixture.tokensOf
import static org.libprunus.json.fixture.JsonReaderFixture.utf8
import static org.libprunus.json.fixture.JsonReaderFixture.utf8Bytes

import spock.lang.Specification

class JsonReaderSpec extends Specification {

    private static final String RICH_DOCUMENT = '{"name":"café 😀","list":[1,-0.5e+3,true,false,null],"empty":{}}'
    private static final List<JsonToken> RICH_TOKENS = [
        JsonToken.START_OBJECT,
        JsonToken.MEMBER_NAME, JsonToken.STRING,
        JsonToken.MEMBER_NAME, JsonToken.START_ARRAY, JsonToken.NUMBER, JsonToken.NUMBER, JsonToken.TRUE,
        JsonToken.FALSE, JsonToken.NULL, JsonToken.END_ARRAY,
        JsonToken.MEMBER_NAME, JsonToken.START_OBJECT, JsonToken.END_OBJECT,
        JsonToken.END_OBJECT
    ]
    private static final JsonReadResult ACCEPTED = new JsonReadResult.Accepted()

    def "opening an empty object delivers its two tokens at their positions and accepts the document"() {
        given:
        def reader = open('{}')
        def cursor = reader.cursor()

        when:
        def seen = drain(cursor)
        def result = reader.finish()

        then:
        verifyAll {
            tokensOf(seen) == [JsonToken.START_OBJECT, JsonToken.END_OBJECT]
            seen*.column == [1L, 2L]
            seen*.line == [1L, 1L]
            result == ACCEPTED
        }
    }

    def "advancing the cursor after finish throws and does not move it, whether the document was accepted or rejected"() {
        given:
        def reader = open(text)
        def cursor = reader.cursor()
        drain(cursor)
        reader.finish()
        def tokenBefore = cursor.token()
        def positionBefore = cursor.position()

        when:
        cursor.next()

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'reader is finished'
            cursor.token() == tokenBefore
            cursor.position() == positionBefore
        }

        where:
        text << ['{}', '[1,,2]']
    }

    def "opening a mixed document delivers every token with decoded names, strings and original numerals"() {
        given:
        def reader = open(RICH_DOCUMENT)

        when:
        def seen = drain(reader.cursor())
        def result = reader.finish()

        then:
        verifyAll {
            tokensOf(seen) == RICH_TOKENS
            seen.findAll { it.text != null }*.text == ['name', 'café 😀', 'list', '1', '-0.5e+3', 'empty']
            result == ACCEPTED
        }
    }

    def "opening an empty input delivers no token and refuses it as syntax at the first position"() {
        given:
        def reader = JsonReader.open(utf8Bytes(''), ROOMY)
        def cursor = reader.cursor()

        when:
        def advanced = cursor.next()
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            !advanced
            rejected.kind() == JsonFailure.JSON_SYNTAX
            rejected.position() == new LineColumn(1L, 1L)
        }
    }

    def "reading through every two-chunk split of a multibyte document gives the tokens of a single chunk"() {
        given:
        byte[] content = utf8(RICH_DOCUMENT)
        def expected = drain(open(content).cursor())

        when:
        def mismatches = (1..<content.length).findAll { int splitIndex ->
            def reader = JsonReader.fromChunks(RecordingChunkSource.splitAt(content, splitIndex), bytesOf(content), ROOMY)
            def seen = drain(reader.cursor())
            seen.toString() != expected.toString() || reader.finish() != ACCEPTED
        }

        then:
        verifyAll {
            expected.size() == RICH_TOKENS.size()
            mismatches == []
        }
    }

    def "reading from one byte chunks gives the tokens of a single chunk and never asks for more than the chunk array"() {
        given:
        byte[] content = utf8(RICH_DOCUMENT)
        def source = RecordingChunkSource.splitEvery(content, 1)
        def reader = JsonReader.fromChunks(source, bytesOf(content), ROOMY)

        when:
        def seen = drain(reader.cursor())
        def result = reader.finish()

        then:
        verifyAll {
            tokensOf(seen) == RICH_TOKENS
            result == ACCEPTED
            source.bytesReturned() == content.length
            source.largestReturn() == 1
        }
    }

    def "the cursors of a reader are views over one shared position"() {
        given:
        def reader = open('[1,2]')

        when:
        def first = reader.cursor()
        def second = reader.cursor()
        first.next()
        second.next()
        def afterSecond = [first.token(), first.text(), second.token(), second.text()]
        first.next()

        then:
        verifyAll {
            afterSecond == [JsonToken.NUMBER, '1', JsonToken.NUMBER, '1']
            second.token() == JsonToken.NUMBER
            second.text() == '2'
            first.text() == '2'
        }
    }

    def "finishing after consuming only the opener checks the rest of a valid document and accepts it"() {
        given:
        def reader = open('{"a":[1,2,3],"b":true}')
        def cursor = reader.cursor()
        cursor.next()

        when:
        def result = reader.finish()

        then:
        verifyAll {
            result == ACCEPTED
            cursor.token() == JsonToken.START_OBJECT
        }
    }

    def "finishing after consuming only the opener finds a later syntax error at its original position"() {
        given:
        def reader = open('{"a":[1,2,3],"b":}')
        reader.cursor().next()

        when:
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            rejected.kind() == JsonFailure.JSON_SYNTAX
            rejected.position() == new LineColumn(1L, 18L)
        }
    }

    def "finishing after a rejection repeats the same result and the cursor stays exhausted"() {
        given:
        def reader = open('[1,,2]')
        def cursor = reader.cursor()
        drain(cursor)

        when:
        def first = reader.finish()
        def second = reader.finish()

        then:
        verifyAll {
            first == second
            rejection(first).kind() == JsonFailure.JSON_SYNTAX
            rejection(first).position() == new LineColumn(1L, 4L)
        }
    }

    def "a second root after the first completes is refused at its start and delivers no further token"() {
        given:
        def reader = open(text)
        def cursor = reader.cursor()

        when:
        def seen = drain(cursor)
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            tokensOf(seen) == [JsonToken.START_OBJECT, JsonToken.END_OBJECT]
            rejected.kind() == JsonFailure.JSON_SYNTAX
            rejected.position() == new LineColumn(1L, column)
        }

        where:
        text      | column
        '{} {}'   | 4L
        '{}x'     | 3L
        '{},'     | 3L
    }

    def "refusing #scenario returns #kind at its original position"() {
        given:
        byte[] content = rawBytes ?: utf8(text)
        def reader = JsonReader.open(bytesOf(content), limits)

        when:
        drain(reader.cursor())
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            rejected.kind() == kind
            rejected.position() == new LineColumn(line, column)
        }

        where:
        scenario                 | text                                    | rawBytes                                                                          | limits                  | kind                                | line | column
        'trailing comma'         | '{"a":1,}'                              | null                                                                              | ROOMY                   | JsonFailure.JSON_SYNTAX             | 1L   | 8L
        'second line error'      | '{\r\n  "a": x}'                        | null                                                                              | ROOMY                   | JsonFailure.JSON_SYNTAX             | 2L   | 8L
        'raw surrogate bytes'    | ''                                      | concat(utf8('{"a":"'), unsigned(0xED, 0xA0, 0x80), utf8('"}'))                    | ROOMY                   | JsonFailure.INVALID_UTF8            | 1L   | 7L
        'escaped lone surrogate' | '{"a":"' + escapeOf(0xD800) + '"}'      | null                                                                              | ROOMY                   | JsonFailure.UNPAIRED_SURROGATE      | 1L   | 7L
        'escaped noncharacter'   | '{"a":"' + escapeOf(0xFFFF) + '"}'      | null                                                                              | ROOMY                   | JsonFailure.NONCHARACTER            | 1L   | 7L
        'repeated member name'   | '{"a":1,"a":2}'                         | null                                                                              | ROOMY                   | JsonFailure.DUPLICATE_MEMBER        | 1L   | 8L
        'over the text budget'   | '[1,2,3,4,5]'                           | null                                                                              | new JsonLimits(8L, 4)   | JsonFailure.TEXT_LENGTH             | 1L   | 9L
        'over the depth bound'   | '[[[]]]'                                | null                                                                              | new JsonLimits(64L, 2)  | JsonFailure.NESTING_DEPTH           | 1L   | 3L
    }

    def "the reader accepts a number outside binary64 and delivers its original spelling"() {
        given:
        def literal = '1e999'
        def reader = open(literal)

        when:
        def seen = drain(reader.cursor())
        def result = reader.finish()

        then:
        verifyAll {
            tokensOf(seen) == [JsonToken.NUMBER]
            seen*.text == [literal]
            result == ACCEPTED
        }
    }

    def "an exact fit of the text budget is accepted and one more code point is refused as text length"() {
        given:
        def exact = open('[1,2,3,4]', new JsonLimits(9L, 4))
        def over = open('[1,2,3,4] ', new JsonLimits(9L, 4))

        when:
        drain(exact.cursor())
        drain(over.cursor())
        def exactResult = exact.finish()
        def overResult = rejection(over.finish())

        then:
        verifyAll {
            exactResult == ACCEPTED
            overResult.kind() == JsonFailure.TEXT_LENGTH
            overResult.position() == new LineColumn(1L, 10L)
        }
    }
}
