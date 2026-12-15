package org.libprunus.json

import static org.libprunus.json.fixture.JsonReaderFixture.drain
import static org.libprunus.json.fixture.JsonReaderFixture.open
import static org.libprunus.json.fixture.JsonTreeGateFixture.nestedArrays
import static org.libprunus.json.fixture.JsonTreeGateFixture.objectOf
import static org.libprunus.json.fixture.JsonWritingFixture.codePoint
import static org.libprunus.json.fixture.JsonWritingFixture.sha256
import static org.libprunus.json.fixture.JsonWritingFixture.text
import static org.libprunus.json.fixture.JsonWritingFixture.utf8

import org.libprunus.core.bytes.Bytes
import org.libprunus.json.fixture.RefusalLog
import spock.lang.Isolated
import spock.lang.Specification

@Isolated
class JsonRefusalIntegrationSpec extends Specification {

    private static final JsonLimits LIMITS = new JsonLimits(64L, 1)
    private static final String PRIVATE_MEMBER = 'private-member'
    private static final String PRIVATE_TEXT = 'private-content'
    private static final String SURROGATE = codePoint(0xD800)
    private static final String NONCHARACTER = codePoint(0xFFFF)

    def "the reader logs #kind once and stops before publishing the refused token"() {
        given:
        def reader = open(document, LIMITS)
        def cursor = reader.cursor()
        def log = new RefusalLog()

        when:
        def delivered = drain(cursor)*.token
        def result = reader.finish()

        then:
        verifyAll {
            delivered == prefix
            result == new JsonReadResult.Rejected(kind, new LineColumn(1L, column))
            reader.finish().is(result)
            log.recordedOnly("JSON refused: rule=$kind operation=read")
        }

        cleanup:
        log?.close()

        where:
        document                                  || kind                           | column | prefix
        utf8('1 2')                               || JsonFailure.JSON_SYNTAX        | 3L     | [JsonToken.NUMBER]
        [0x31, 0x20, 0xFF] as byte[]               || JsonFailure.INVALID_UTF8      | 3L     | [JsonToken.NUMBER]
        utf8('"\\ud800"')                         || JsonFailure.UNPAIRED_SURROGATE | 2L     | []
        utf8('"\\uffff"')                         || JsonFailure.NONCHARACTER      | 2L     | []
        utf8('{"a":1,"a":2}')                     || JsonFailure.DUPLICATE_MEMBER   | 8L     | [JsonToken.START_OBJECT, JsonToken.MEMBER_NAME, JsonToken.NUMBER]
        utf8('[[]]')                             || JsonFailure.NESTING_DEPTH      | 2L     | [JsonToken.START_ARRAY]
    }

    def "retainValue returns no range when the reader refuses #kind after the opening token"() {
        given:
        def reader = open(document, limits)
        def cursor = reader.cursor()
        assert cursor.next()
        assert cursor.token() == JsonToken.START_ARRAY
        def log = new RefusalLog()

        when:
        def range = cursor.retainValue()
        def advanced = cursor.next()
        def result = reader.finish()

        then:
        verifyAll {
            range == null
            !advanced
            result == new JsonReadResult.Rejected(kind, new LineColumn(1L, column))
            log.recordedOnly("JSON refused: rule=$kind operation=read")
        }

        cleanup:
        log?.close()

        where:
        document      | limits                 || kind                      | column
        '[1,,2]'      | LIMITS                 || JsonFailure.JSON_SYNTAX    | 4L
        '[[]]'        | LIMITS                 || JsonFailure.NESTING_DEPTH  | 2L
        '[1,2,3,4,5]' | new JsonLimits(8L, 1) || JsonFailure.TEXT_LENGTH    | 9L
    }

    def "the tree gate logs #kind once and returns a position without issuing a proof"() {
        given:
        def log = new RefusalLog()

        when:
        def result = JsonTreeGate.check(root, LIMITS, [])

        then:
        verifyAll {
            result == new JsonTreeResult.Rejected(kind, new JsonTreePosition(slots))
            log.recordedOnly("JSON refused: rule=$kind operation=treeCheck")
        }

        cleanup:
        log?.close()

        where:
        root                                                                   || kind                                    | slots
        text(PRIVATE_TEXT + SURROGATE)                                         || JsonTreeResult.Kind.UNPAIRED_SURROGATE  | []
        text(PRIVATE_TEXT + NONCHARACTER)                                      || JsonTreeResult.Kind.NONCHARACTER        | []
        objectOf(PRIVATE_MEMBER, JsonNull.NULL, PRIVATE_MEMBER, JsonNull.NULL) || JsonTreeResult.Kind.DUPLICATE_MEMBER    | [1]
        nestedArrays(2)                                                        || JsonTreeResult.Kind.NESTING_DEPTH       | [0]
        new JsonArray([new JsonNumber('1e999')])                               || JsonTreeResult.Kind.NUMBER_OUT_OF_RANGE | [0]
    }

    def "a finished writer logs a refused emit once and preserves the published bytes and digest"() {
        given:
        def digest = Sha256Sink.open()
        def writer = JsonWriter.ordinary(JsonOutput.bytesAndDigest(digest))
        assert writer.emit(JsonToken.NULL, null)
        def finished = writer.finish()
        def log = new RefusalLog()

        when:
        writer.emit(JsonToken.STRING, PRIVATE_TEXT)

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'writer is finished'
            writer.finish().is(finished)
            finished == new JsonWriteResult.Written(Bytes.copyOf(utf8('null')))
            digest.finish().toArray() == sha256(utf8('null'))
            log.recordedOnly('JSON refused: rule=WRITER_FINISHED operation=write')
        }

        cleanup:
        log?.close()
    }

    def "the ordinary writer logs #scenario once without writing the refused token"() {
        given:
        def digest = Sha256Sink.open()
        def writer = JsonWriter.ordinary(JsonOutput.bytesAndDigest(digest))
        assert writer.emit(JsonToken.START_ARRAY, null)
        def log = new RefusalLog()

        when:
        writer.emit(token, payload)

        then:
        def failure = thrown(expectedType)
        verifyAll {
            failure.message == message
            writer.emit(JsonToken.END_ARRAY, null)
            writer.finish() == new JsonWriteResult.Written(Bytes.copyOf(utf8('[]')))
            digest.finish().toArray() == sha256(utf8('[]'))
            log.recordedOnly(expectedLog)
        }

        cleanup:
        log?.close()

        where:
        scenario                | token               | payload                     || expectedType             | message                                         | expectedLog
        'unexpected text'        | JsonToken.NULL      | PRIVATE_TEXT                || IllegalArgumentException | 'token and text do not match'                    | 'JSON refused: rule=TOKEN_TEXT operation=write'
        'missing text'           | JsonToken.STRING    | null                        || IllegalArgumentException | 'token and text do not match'                    | 'JSON refused: rule=TOKEN_TEXT operation=write'
        'a mismatched closer'    | JsonToken.END_OBJECT| null                        || IllegalStateException    | 'container closer is out of sequence'               | 'JSON refused: rule=JSON_SYNTAX operation=write'
        'a member in an array'  | JsonToken.MEMBER_NAME | PRIVATE_MEMBER           || IllegalStateException    | 'member name is out of sequence'                 | 'JSON refused: rule=JSON_SYNTAX operation=write'
        'an invalid number'      | JsonToken.NUMBER    | '01'                        || IllegalArgumentException | 'invalid JSON number literal'                    | 'JSON refused: rule=JSON_SYNTAX operation=write'
        'a lone surrogate'       | JsonToken.STRING    | PRIVATE_TEXT + SURROGATE    || IllegalArgumentException | 'quoted text contains an invalid I-JSON character' | 'JSON refused: rule=UNPAIRED_SURROGATE operation=write'
        'a noncharacter'         | JsonToken.STRING    | PRIVATE_TEXT + NONCHARACTER || IllegalArgumentException | 'quoted text contains an invalid I-JSON character' | 'JSON refused: rule=NONCHARACTER operation=write'
    }

    def "finishing an incomplete document logs once and leaves the writer open for its closer"() {
        given:
        def digest = Sha256Sink.open()
        def writer = JsonWriter.ordinary(JsonOutput.bytesAndDigest(digest))
        assert writer.emit(JsonToken.START_ARRAY, null)
        def log = new RefusalLog()

        when:
        writer.finish()

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'document is incomplete'
            writer.emit(JsonToken.END_ARRAY, null)
            writer.finish() == new JsonWriteResult.Written(Bytes.copyOf(utf8('[]')))
            digest.finish().toArray() == sha256(utf8('[]'))
            log.recordedOnly('JSON refused: rule=JSON_SYNTAX operation=write')
        }

        cleanup:
        log?.close()
    }

    def "the canonical writer logs a duplicate once and keeps the digest at the accepted member"() {
        given:
        def root = objectOf(PRIVATE_MEMBER, JsonNull.NULL, PRIVATE_MEMBER, text(PRIVATE_TEXT))
        def digest = Sha256Sink.open()
        def output = JsonOutput.bytesAndDigest(digest)
        def log = new RefusalLog()

        when:
        JsonWriter.canonical(root, output)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'duplicate JSON member name'
            digest.finish().toArray() == sha256(utf8('{"private-member":null'))
            log.recordedOnly('JSON refused: rule=DUPLICATE_MEMBER operation=write')
        }

        cleanup:
        log?.close()
    }

    def "the canonical writer logs a number outside binary64 once and writes no bytes"() {
        given:
        def digest = Sha256Sink.open()
        def output = JsonOutput.bytesAndDigest(digest)
        def log = new RefusalLog()

        when:
        def result = JsonWriter.canonical(new JsonNumber('1e999'), output)

        then:
        verifyAll {
            result == new JsonWriteResult.Rejected(JsonWriteResult.Kind.NUMBER_OUT_OF_RANGE)
            digest.finish().toArray() == sha256(new byte[0])
            log.recordedOnly('JSON refused: rule=NUMBER_OUT_OF_RANGE operation=write')
        }

        cleanup:
        log?.close()
    }

    def "an invalid writer budget logs the write operation once without writing output"() {
        given:
        def digest = Sha256Sink.open()
        def output = JsonOutput.bytesAndDigest(digest)
        def log = new RefusalLog()

        when:
        JsonWriter.ordinary(0L, output)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'maxWrittenCodePoints out of range'
            digest.finish().toArray() == sha256(new byte[0])
            log.recordedOnly('JSON refused: rule=TEXT_LENGTH operation=write')
        }

        cleanup:
        log?.close()
    }
}
