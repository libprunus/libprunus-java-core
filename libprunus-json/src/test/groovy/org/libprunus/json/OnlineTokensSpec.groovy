package org.libprunus.json

import static org.libprunus.json.fixture.JsonReaderFixture.bytesOf
import static org.libprunus.json.fixture.JsonReaderFixture.concat
import static org.libprunus.json.fixture.JsonReaderFixture.utf8
import static org.libprunus.json.fixture.JsonReaderFixture.utf8Bytes

import spock.lang.Specification

class OnlineTokensSpec extends Specification {

    private static final JsonLimits ROOMY = new JsonLimits(100_000L, 16)
    private static final int PARSER_WINDOW_CODE_UNITS = 9_000

    private static OnlineTokens opened(String text, JsonLimits limits = ROOMY) {
        new OnlineTokens(RecordingChunkSource.of([utf8(text)]), utf8Bytes(text), limits)
    }

    private static JsonReadResult finished(String text, JsonLimits limits = ROOMY) {
        opened(text, limits).finish()
    }

    private static JsonReadResult.Rejected rejectedAt(JsonFailure kind, long line, long column) {
        new JsonReadResult.Rejected(kind, new LineColumn(line, column))
    }

    def "token and position before the first advance are refused and text is refused as absent"() {
        given:
        def tokens = opened('[1]')

        when:
        tokens."$read"()

        then:
        def failure = thrown(IllegalStateException)
        failure.message == message

        where:
        read       || message
        'token'    || 'cursor has no current token'
        'position' || 'cursor has no current token'
        'text'     || 'token has no text'
    }

    def "text of a token that carries none is refused and the cursor stays where it was"() {
        given:
        def tokens = opened('[null]')
        tokens.next()

        when:
        tokens.text()

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'token has no text'
            tokens.token() == JsonToken.START_ARRAY
            tokens.position() == new LineColumn(1L, 1L)
        }
    }

    def "next, skipValue and retainValue after finish are refused and the last token stays visible"() {
        given:
        def tokens = opened('[1]')
        tokens.next()
        tokens.next()
        def result = tokens.finish()

        when:
        tokens."$operation"()

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'reader is finished'
            result == new JsonReadResult.Accepted()
            tokens.token() == JsonToken.NUMBER
            tokens.text() == '1'
        }

        where:
        operation << ['next', 'skipValue', 'retainValue']
    }

    def "finish returns the same result object every time and restores the token it started from"() {
        given:
        def tokens = opened('[1, 2]')
        tokens.next()

        when:
        def first = tokens.finish()
        def second = tokens.finish()

        then:
        verifyAll {
            first == new JsonReadResult.Accepted()
            second.is(first)
            tokens.token() == JsonToken.START_ARRAY
            tokens.position() == new LineColumn(1L, 1L)
        }
    }

    def "finish before any advance accepts a valid document and leaves no current token"() {
        given:
        def tokens = opened('{"a":[true]}')

        when:
        def result = tokens.finish()
        tokens.token()

        then:
        thrown(IllegalStateException)
        result == new JsonReadResult.Accepted()
    }

    def "a rejected reader reports the same rejection again and further advances return false"() {
        given:
        def tokens = opened('[1,')
        while (tokens.next()) {}

        expect:
        verifyAll {
            !tokens.next()
            tokens.finish() == rejectedAt(JsonFailure.JSON_SYNTAX, 1L, 4L)
            tokens.finish().is(tokens.finish())
        }
    }

    def "skipValue on a scalar returns true without moving, on a container ends on its closer and on a broken one returns false"() {
        given:
        def tokens = opened(text)
        advances.times { tokens.next() }

        when:
        def skipped = tokens.skipValue()

        then:
        verifyAll {
            skipped == expected
            tokens.token() == last
            tokens.position() == lastPosition
        }

        where:
        text      | advances || expected | last                  | lastPosition
        '[1]'     | 2        || true     | JsonToken.NUMBER      | new LineColumn(1L, 2L)
        '[[1],2]' | 2        || true     | JsonToken.END_ARRAY   | new LineColumn(1L, 4L)
        '[[1,'    | 2        || false    | JsonToken.START_ARRAY | new LineColumn(1L, 2L)
    }

    def "skipValue on a member name or a closer is refused without moving"() {
        given:
        def tokens = opened('{"a":1}')
        advances.times { tokens.next() }

        when:
        tokens.skipValue()

        then:
        thrown(IllegalStateException)
        tokens.token() == stays

        where:
        advances || stays
        2        || JsonToken.MEMBER_NAME
        4        || JsonToken.END_OBJECT
    }

    def "retainValue of a scalar and of a container yields a range and a broken container yields null"() {
        given:
        def tokens = opened(text)
        advances.times { tokens.next() }

        when:
        def range = tokens.retainValue()

        then:
        verifyAll {
            (range != null) == retained
            tokens.token() == last
        }

        where:
        text      | advances || retained | last
        '[1]'     | 2        || true     | JsonToken.NUMBER
        '[[1],2]' | 2        || true     | JsonToken.END_ARRAY
        '[[1,'    | 2        || false    | JsonToken.NUMBER
    }

    def "a duplicate member name met while a later syntax error is pending is reported as the duplicate at the second name"() {
        expect:
        finished('{"a":1,"a" 2}') == rejectedAt(JsonFailure.DUPLICATE_MEMBER, 1L, 8L)
    }

    def "a member name with a faulty character met while a later syntax error is pending is reported as that fault"() {
        expect:
        finished(text) == rejectedAt(kind, 1L, column)

        where:
        text                  || kind                            | column
        '{"\\ud800" 2}'       || JsonFailure.UNPAIRED_SURROGATE  | 3L
        '{"a":1,"\\ufdd0" 2}' || JsonFailure.NONCHARACTER        | 9L
    }

    def "a string with a fault met before an invalid escape in the same string is reported as that fault"() {
        expect:
        finished('["\\ufdd0\\x"]') == rejectedAt(JsonFailure.NONCHARACTER, 1L, 3L)
    }

    def "a lone high surrogate escape followed by #scenario is reported as the unpaired surrogate at its own position, before the later fault"() {
        given:
        def tokens = new OnlineTokens(RecordingChunkSource.of([content]), bytesOf(content), ROOMY)

        expect:
        tokens.finish() == rejectedAt(JsonFailure.UNPAIRED_SURROGATE, 1L, 3L)

        where:
        scenario                         | content
        'a raw tab'                      | utf8('["\\ud800\t"]')
        'a raw control character'        | utf8('["\\ud800\u0001"]')
        'a raw invalid byte'             | concat(utf8('["\\ud800'), [0xFF] as byte[], utf8('"]'))
        'an unknown escape letter'       | utf8('["\\ud800\\x"]')
        'a malformed hexadecimal escape' | utf8('["\\ud800\\u12g4"]')
        'the end of the input'           | utf8('["\\ud800')
    }

    def "finish rejects a document whose string has a fault that finish only discards, at the fault"() {
        expect:
        finished(text) == rejectedAt(kind, 1L, column)

        where:
        text                                 || kind                           | column
        '["\\ud800"]'                        || JsonFailure.UNPAIRED_SURROGATE | 3L
        '[1,"x\\ufdd0"]'                     || JsonFailure.NONCHARACTER       | 6L
        '{"a":"\\udc00"}'                    || JsonFailure.UNPAIRED_SURROGATE | 7L
        '["' + 'a' * 20_000 + '\\ud800"]'    || JsonFailure.UNPAIRED_SURROGATE | 20_003L
    }

    def "skipValue over a container whose string has a fault returns false, keeps the opener visible and finishes as rejected at the fault"() {
        given:
        def tokens = opened('[[1,"\\ud800"],2]')
        tokens.next()
        tokens.next()

        when:
        def skipped = tokens.skipValue()

        then:
        verifyAll {
            !skipped
            tokens.token() == JsonToken.START_ARRAY
            tokens.position() == new LineColumn(1L, 2L)
            tokens.finish() == rejectedAt(JsonFailure.UNPAIRED_SURROGATE, 1L, 6L)
        }
    }

    def "skipValue over a string holding a fault beyond the first parser window returns false and finishes as rejected at the fault"() {
        given:
        def tokens = opened('[["' + 'a' * 20_000 + '\\ud800"],2]')
        tokens.next()
        tokens.next()

        when:
        def skipped = tokens.skipValue()

        then:
        verifyAll {
            !skipped
            tokens.token() == JsonToken.START_ARRAY
            tokens.finish() == rejectedAt(JsonFailure.UNPAIRED_SURROGATE, 1L, 20_004L)
        }
    }

    def "the advance that finds a text length boundary after the root returns false itself and so does each later one"() {
        given:
        def tokens = opened('1  ', new JsonLimits(2L, 4))

        when:
        def advances = (1..3).collect { tokens.next() }

        then:
        verifyAll {
            advances == [true, false, false]
            tokens.finish() == rejectedAt(JsonFailure.TEXT_LENGTH, 1L, 3L)
        }
    }

    def "a rejection ends with no open object scope and no member name held by the work set"() {
        given:
        def tokens = opened('{"a":1,"child":{"b":2,"b":3}}')

        when:
        def result = tokens.finish()

        then:
        verifyAll {
            result == rejectedAt(JsonFailure.DUPLICATE_MEMBER, 1L, 23L)
            tokens.@duplicateNames.@activeDepth == 0
            tokens.@duplicateNames.@reusable.every { it.@names.isEmpty() }
        }
    }

    def "a constraint failure of the parser is reported as the text length boundary latched by the reader and else at the parser offset"() {
        given:
        def tokens = opened(text, new JsonLimits(limit, 4))
        def parser = tokens.@stage.parser()
        advances.times { tokens.next() }

        when:
        def reported = tokens.rejectConstraint(parser)
        def result = tokens.finish()

        then:
        verifyAll {
            !reported
            result instanceof JsonReadResult.Rejected
            result.kind() == JsonFailure.TEXT_LENGTH
            result.position() == expectedPosition
        }

        where:
        text        | limit | advances || expectedPosition
        '[1,2,3,4]' | 3L    | 1        || new LineColumn(1L, 4L)
        '[1]'       | 10L   | 0        || new LineColumn(1L, 1L)
    }

    def "a syntax error after a plain member name is reported at the error and not as a name problem"() {
        expect:
        finished(text) == rejectedAt(JsonFailure.JSON_SYNTAX, 1L, column)

        where:
        text           || column
        '{"a":}'       || 6L
        '{"a":1,"b":}' || 12L
    }

    def "a second root value after more than one parser window of whitespace is refused at its start"() {
        given:
        def text = '1' + ' ' * PARSER_WINDOW_CODE_UNITS + '2'

        expect:
        finished(text) == rejectedAt(JsonFailure.JSON_SYNTAX, 1L, PARSER_WINDOW_CODE_UNITS + 2L)
    }

    def "a syntax error after more than one parser window of whitespace is refused at the first non whitespace character"() {
        given:
        def text = '1' + ' ' * PARSER_WINDOW_CODE_UNITS + 'x'

        expect:
        finished(text) == rejectedAt(JsonFailure.JSON_SYNTAX, 1L, PARSER_WINDOW_CODE_UNITS + 2L)
    }

    def "trailing whitespace of any length after the root is accepted"() {
        expect:
        finished('1' + ' \r\n\t' * 5000) == new JsonReadResult.Accepted()
    }

    def "a text length boundary reached after the root takes precedence over a clean end"() {
        expect:
        finished('1  ', new JsonLimits(2L, 4)) == rejectedAt(JsonFailure.TEXT_LENGTH, 1L, 3L)
    }

    def "an encoding fault after the root is refused as invalid UTF-8 at its start"() {
        given:
        def content = [0x31, 0x20, 0xFF] as byte[]
        def tokens = new OnlineTokens(RecordingChunkSource.of([content]), bytesOf(content), ROOMY)

        expect:
        tokens.finish() == rejectedAt(JsonFailure.INVALID_UTF8, 1L, 3L)
    }

    def "a root string with a fault before an invalid escape is reported as the fault, also at offset zero"() {
        expect:
        finished('"\\ufdd0\\x"') == rejectedAt(JsonFailure.NONCHARACTER, 1L, 2L)
    }

    def "every rejection ends the token stream: the failing advance returns false, the delivered tokens stop and finish repeats it"() {
        given:
        def tokens = opened(text)
        def delivered = []
        while (tokens.next()) {
            delivered << tokens.token()
        }

        expect:
        verifyAll {
            delivered == expectedTokens
            !tokens.next()
            tokens.finish() instanceof JsonReadResult.Rejected
        }

        where:
        text                                              || expectedTokens
        '1' + ' ' * PARSER_WINDOW_CODE_UNITS + '2'        || [JsonToken.NUMBER]
        '1' + ' ' * PARSER_WINDOW_CODE_UNITS + 'x'        || [JsonToken.NUMBER]
        '1 2'                                             || [JsonToken.NUMBER]
        '{"a":1,"a" 2}'                                   || [JsonToken.START_OBJECT, JsonToken.MEMBER_NAME, JsonToken.NUMBER]
        '{"\\ud800" 2}'                                   || [JsonToken.START_OBJECT]
        '["\\ufdd0\\x"]'                                  || [JsonToken.START_ARRAY]
        '{"a":}'                                          || [JsonToken.START_OBJECT]
    }

    def "an accepted document releases its position records and closes its parser and enters the finished stage"() {
        given:
        def tokens = opened('[\n' * 1 + '1\n]')
        def parser = tokens.@stage.parser()
        assert tokens.@stage.getClass().simpleName == 'Reading'
        assert !parser.isClosed()

        when:
        tokens.finish()

        then:
        verifyAll {
            tokens.@stage.getClass().simpleName == 'Finished'
            parser.isClosed()
            tokens.@origins.@coordinates.isEmpty()
            tokens.@origins.@whitespace.isEmpty()
        }
    }

    def "a rejected document releases the same records and closes its parser"() {
        given:
        def tokens = opened('[\n1,')
        def parser = tokens.@stage.parser()
        assert !parser.isClosed()

        when:
        tokens.finish()

        then:
        verifyAll {
            tokens.@stage.getClass().simpleName == 'Finished'
            parser.isClosed()
            tokens.@origins.@coordinates.isEmpty()
            tokens.@origins.@whitespace.isEmpty()
        }
    }

    def "a finished document has closed its reader so that a further read throws IOException"() {
        given:
        def tokens = opened(text)
        assert tokens.@reader.read(new char[0], 0, 0) == 0

        when:
        tokens.finish()
        tokens.@reader.read(new char[1], 0, 1)

        then:
        def failure = thrown(IOException)
        failure.message == 'reader is closed'

        where:
        text << ['[\n1\n]', '[\n1,']
    }

    def "position records behind the cursor are dropped while a long document is read"() {
        given:
        def tokens = opened('[' + '1,\n' * 3000 + '1]')

        when:
        def advanced = (1..3001).collect { tokens.next() }

        then:
        verifyAll {
            advanced.every()
            tokens.@origins.@coordinates.size() <= 2
        }
    }
}
