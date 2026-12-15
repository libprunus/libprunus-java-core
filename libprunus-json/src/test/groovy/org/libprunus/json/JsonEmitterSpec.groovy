package org.libprunus.json

import static org.libprunus.json.fixture.JsonWritingFixture.utf8

import spock.lang.Specification

class JsonEmitterSpec extends Specification {

    private static final long AMPLE = 1_000L
    private static final String DOCUMENT = '{"a":[1,"b\\n"],"c":null}'
    private static final List DOCUMENT_TOKENS = [
        [JsonToken.START_OBJECT, null], [JsonToken.MEMBER_NAME, 'a'], [JsonToken.START_ARRAY, null], [JsonToken.NUMBER, '1'],
        [JsonToken.STRING, 'b\n'], [JsonToken.END_ARRAY, null], [JsonToken.MEMBER_NAME, 'c'], [JsonToken.NULL, null],
        [JsonToken.END_OBJECT, null]]
    private static final List<Long> CUMULATIVE_WIDTHS = [1L, 4L, 6L, 7L, 13L, 14L, 18L, 23L, 24L]

    private static JsonEmitter ordinary(long budget, List<String> journal = [], RecordingByteSink sink = new RecordingByteSink(journal)) {
        new JsonEmitter(budget, JsonOutput.withBytes(sink))
    }

    def "an out of range budget #budget is refused at construction"() {
        when:
        new JsonEmitter(budget, JsonOutput.withBytes(new RecordingByteSink([])))

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'maxWrittenCodePoints out of range'

        where:
        budget << [0L, -1L, JsonLimits.MAXIMUM_REPRESENTABLE_CODE_POINTS + 1L]
    }

    def "the largest representable budget is accepted"() {
        expect:
        ordinary(JsonLimits.MAXIMUM_REPRESENTABLE_CODE_POINTS).emit(JsonToken.NULL, null)
    }

    def "a rejected emitter refuses every later token without writing and finishes as rejected"() {
        given:
        def sink = new RecordingByteSink([])
        def emitter = ordinary(1L, [], sink)
        emitter.emit(JsonToken.START_ARRAY, null)

        when:
        def refused = emitter.emit(JsonToken.NULL, null)
        def later = emitter.emit(JsonToken.END_ARRAY, null)
        def result = emitter.finish()

        then:
        verifyAll {
            !refused
            !later
            result == new JsonWriteResult.Rejected(JsonWriteResult.Kind.TEXT_LENGTH)
            sink.received() == utf8('[')
            sink.sealCalls == 0
        }
    }

    def "a finished emitter refuses further tokens and keeps its result"() {
        given:
        def sink = new RecordingByteSink([])
        def emitter = ordinary(AMPLE, [], sink)
        emitter.emit(JsonToken.NULL, null)
        def result = emitter.finish()

        when:
        emitter.emit(JsonToken.NULL, null)

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'writer is finished'
            emitter.finish().is(result)
            sink.received() == utf8('null')
            sink.sealCalls == 1
        }
    }

    def "checkFirstMemberQuoteBudget is true while one code point remains and leaves the emitter open"() {
        given:
        def emitter = ordinary(2L)
        emitter.emit(JsonToken.START_OBJECT, null)

        when:
        def admitted = emitter.checkFirstMemberQuoteBudget()

        then:
        verifyAll {
            admitted
            emitter.emit(JsonToken.END_OBJECT, null)
            emitter.finish() instanceof JsonWriteResult.Written
        }
    }

    def "checkFirstMemberQuoteBudget is false once no code point remains and the emitter finishes as text length"() {
        given:
        def emitter = ordinary(1L)
        emitter.emit(JsonToken.START_OBJECT, null)

        when:
        def admitted = emitter.checkFirstMemberQuoteBudget()

        then:
        verifyAll {
            !admitted
            emitter.finish() == new JsonWriteResult.Rejected(JsonWriteResult.Kind.TEXT_LENGTH)
        }
    }

    def "finishing an incomplete document is refused and leaves the emitter usable"() {
        given:
        def sink = new RecordingByteSink([])
        def emitter = ordinary(AMPLE, [], sink)
        steps.each { emitter.emit(it, null) }

        when:
        emitter.finish()

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'document is incomplete'
            sink.sealCalls == 0
        }

        where:
        steps << [[], [JsonToken.START_ARRAY], [JsonToken.START_OBJECT]]
    }

    def "an incomplete document that is later completed finishes as written"() {
        given:
        def emitter = ordinary(AMPLE)
        emitter.emit(JsonToken.START_ARRAY, null)
        try {
            emitter.finish()
        } catch (IllegalStateException ignored) {
        }

        when:
        emitter.emit(JsonToken.END_ARRAY, null)
        def result = emitter.finish()

        then:
        result instanceof JsonWriteResult.Written
    }

    def "an ordinary emitter refuses an invalid number literal without writing it"() {
        given:
        def sink = new RecordingByteSink([])
        def emitter = ordinary(AMPLE, [], sink)

        when:
        emitter.emit(JsonToken.NUMBER, '01')

        then:
        thrown(IllegalArgumentException)
        sink.received().length == 0
    }

    def "an ordinary emitter writes a valid number literal as given and a canonical one rewrites it"() {
        given:
        def ordinarySink = new RecordingByteSink([])
        def canonicalSink = new RecordingByteSink([])
        def ordinaryEmitter = ordinary(AMPLE, [], ordinarySink)
        def canonicalEmitter = JsonEmitter.canonical(AMPLE, JsonOutput.withBytes(canonicalSink))

        when:
        ordinaryEmitter.emit(JsonToken.NUMBER, '1.50')
        canonicalEmitter.emit(JsonToken.NUMBER, '1.50')

        then:
        verifyAll {
            ordinarySink.received() == utf8('1.50')
            canonicalSink.received() == utf8('1.5')
        }
    }

    def "a canonical emitter rejects a number that has no binary64 serialization and writes nothing for it"() {
        given:
        def sink = new RecordingByteSink([])
        def emitter = JsonEmitter.canonical(AMPLE, JsonOutput.withBytes(sink))

        when:
        def accepted = emitter.emit(JsonToken.NUMBER, '1e999')

        then:
        verifyAll {
            !accepted
            emitter.finish() == new JsonWriteResult.Rejected(JsonWriteResult.Kind.NUMBER_OUT_OF_RANGE)
            sink.received().length == 0
        }
    }

    def "a token that needs text without it, or carries text without needing it, is refused as a programming error"() {
        given:
        def emitter = ordinary(AMPLE)

        when:
        emitter.emit(token, text)

        then:
        thrown(IllegalArgumentException)

        where:
        token                  | text
        JsonToken.STRING       | null
        JsonToken.NUMBER       | null
        JsonToken.MEMBER_NAME  | null
        JsonToken.TRUE         | 'x'
        JsonToken.START_ARRAY  | 'x'
        JsonToken.END_OBJECT   | 'x'
    }

    def "tokens in the wrong order are refused as a programming error naming the misplaced token"() {
        given:
        def emitter = ordinary(AMPLE)
        opening.each { emitter.emit(it[0], it[1]) }

        when:
        emitter.emit(misplaced, misplacedText)

        then:
        def failure = thrown(IllegalStateException)
        failure.message == message

        where:
        opening                                                                   | misplaced              | misplacedText || message
        []                                                                        | JsonToken.MEMBER_NAME  | 'a'           || 'member name is out of sequence'
        [[JsonToken.START_ARRAY, null]]                                           | JsonToken.MEMBER_NAME  | 'a'           || 'member name is out of sequence'
        [[JsonToken.START_OBJECT, null], [JsonToken.MEMBER_NAME, 'a']]            | JsonToken.MEMBER_NAME  | 'b'           || 'member name is out of sequence'
        [[JsonToken.NULL, null]]                                                  | JsonToken.NULL         | null          || 'document already has a root value'
        [[JsonToken.START_OBJECT, null]]                                          | JsonToken.NULL         | null          || 'member name is required'
        [[JsonToken.START_OBJECT, null], [JsonToken.MEMBER_NAME, 'a'], [JsonToken.NULL, null]] | JsonToken.STRING | 'x'    || 'member name is required'
        []                                                                        | JsonToken.END_ARRAY    | null          || 'container closer is out of sequence'
        [[JsonToken.START_OBJECT, null]]                                          | JsonToken.END_ARRAY    | null          || 'container closer is out of sequence'
        [[JsonToken.START_ARRAY, null]]                                           | JsonToken.END_OBJECT   | null          || 'container closer is out of sequence'
        [[JsonToken.START_OBJECT, null], [JsonToken.MEMBER_NAME, 'a']]            | JsonToken.END_OBJECT   | null          || 'container closer is out of sequence'
        [[JsonToken.NULL, null]]                                                  | JsonToken.END_ARRAY    | null          || 'container closer is out of sequence'
    }

    def "a quoted text with an unpaired surrogate is refused by an ordinary emitter and written by none of its parts"() {
        given:
        def sink = new RecordingByteSink([])
        def emitter = ordinary(AMPLE, [], sink)

        when:
        emitter.emit(JsonToken.STRING, new String([0xD800] as char[]))

        then:
        thrown(IllegalArgumentException)
        sink.received().length == 0
    }

    def "a budget that ends inside a quoted text rejects it with text length, and one that ends exactly after it accepts"() {
        given:
        def sink = new RecordingByteSink([])
        def emitter = ordinary(budget, [], sink)

        when:
        def accepted = emitter.emit(JsonToken.STRING, 'ab')

        then:
        verifyAll {
            accepted == expected
            sink.received() == written
        }

        where:
        budget || expected | written
        4L     || true     | utf8('"ab"')
        3L     || false    | utf8('"ab')
        2L     || false    | utf8('"')
        1L     || false    | utf8('"')
    }

    def "an escape that does not fit the budget is rejected before any of its bytes are written"() {
        given:
        def sink = new RecordingByteSink([])
        def emitter = ordinary(2L, [], sink)

        when:
        def accepted = emitter.emit(JsonToken.STRING, '\n')

        then:
        verifyAll {
            !accepted
            sink.received() == utf8('"')
            emitter.finish() == new JsonWriteResult.Rejected(JsonWriteResult.Kind.TEXT_LENGTH)
        }
    }

    def "a budget one short of the written output at token #index refuses exactly that token, never writes past the budget and rejects the document"() {
        given:
        def sink = new RecordingByteSink([])
        def budget = CUMULATIVE_WIDTHS[index] - 1L
        def emitter = ordinary(budget, [], sink)
        def accepted = DOCUMENT_TOKENS.take(index).collect { emitter.emit(it[0], it[1]) }

        when:
        def refused = emitter.emit(DOCUMENT_TOKENS[index][0], DOCUMENT_TOKENS[index][1])
        def afterwards = index + 1 < DOCUMENT_TOKENS.size() ? emitter.emit(*DOCUMENT_TOKENS[index + 1]) : false

        then:
        verifyAll {
            accepted.every()
            !refused
            !afterwards
            sink.received().length <= budget
            emitter.finish() == new JsonWriteResult.Rejected(JsonWriteResult.Kind.TEXT_LENGTH)
        }

        where:
        index << (1..<DOCUMENT_TOKENS.size()).toList()
    }

    def "after a budget rejection #description still throws #expected and writes nothing more"() {
        given:
        def sink = new RecordingByteSink([])
        def emitter = ordinary(1L, [], sink)
        emitter.emit(JsonToken.START_ARRAY, null)
        emitter.emit(JsonToken.NULL, null)
        def writtenBeforeMisuse = sink.received()

        when:
        emitter.emit(token, text)

        then:
        thrown(expected)
        verifyAll {
            sink.received() == writtenBeforeMisuse
            emitter.finish() == new JsonWriteResult.Rejected(JsonWriteResult.Kind.TEXT_LENGTH)
        }

        where:
        description                      | token                 | text  || expected
        'a closer without its container' | JsonToken.END_OBJECT  | null  || IllegalStateException
        'a member name inside an array'  | JsonToken.MEMBER_NAME | 'a'   || IllegalStateException
        'a string without text'          | JsonToken.STRING      | null  || IllegalArgumentException
        'a literal that carries text'    | JsonToken.TRUE        | 'x'   || IllegalArgumentException
        'an invalid number literal'      | JsonToken.NUMBER      | '01'  || IllegalArgumentException
        'an unpaired surrogate string'   | JsonToken.STRING      | new String([0xD800] as char[]) || IllegalArgumentException
    }

    def "a budget that ends before the #fragment of the second element refuses it and commits only what came before"() {
        given:
        def sink = new RecordingByteSink([])
        def emitter = ordinary(budget, [], sink)
        emitter.emit(JsonToken.START_ARRAY, null)
        emitter.emit(JsonToken.STRING, 'a')

        when:
        def accepted = emitter.emit(JsonToken.STRING, 'b')

        then:
        verifyAll {
            !accepted
            sink.received() == utf8(committed)
            emitter.finish() == new JsonWriteResult.Rejected(JsonWriteResult.Kind.TEXT_LENGTH)
        }

        where:
        fragment        | budget || committed
        'comma'         | 4L     || '["a"'
        'opening quote' | 5L     || '["a",'
    }

    def "a budget of exactly the written output accepts the whole document"() {
        given:
        def sink = new RecordingByteSink([])
        def emitter = ordinary(CUMULATIVE_WIDTHS.last(), [], sink)

        when:
        def accepted = DOCUMENT_TOKENS.collect { emitter.emit(it[0], it[1]) }

        then:
        verifyAll {
            accepted.every()
            emitter.finish() instanceof JsonWriteResult.Written
            sink.received() == utf8(DOCUMENT)
        }
    }

    def "the quoted text scratch holds no reference to the written text after a string, accepted or rejected"() {
        given:
        def emitter = ordinary(budget)

        when:
        emitter.emit(JsonToken.STRING, 'abcdef')

        then:
        emitter.quoted.source() == ''

        where:
        budget << [AMPLE, 3L]
    }
}
