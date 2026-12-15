package org.libprunus.json

import static org.libprunus.json.fixture.JsonReaderFixture.ROOMY
import static org.libprunus.json.fixture.JsonReaderFixture.utf8Bytes
import static org.libprunus.json.fixture.StringSpanFixture.LITERAL
import static org.libprunus.json.fixture.StringSpanFixture.LITERAL_BYTE_LENGTH
import static org.libprunus.json.fixture.StringSpanFixture.advanceToLiteral
import static org.libprunus.json.fixture.StringSpanFixture.expectedMapping
import static org.libprunus.json.fixture.StringSpanFixture.observedMapping
import static org.libprunus.json.fixture.StringSpanFixture.spansOf

import spock.lang.Specification

class JsonStringSpanIntegrationSpec extends Specification {

    private static final JsonReadResult ACCEPTED = new JsonReadResult.Accepted()
    private static final String LONG_DOCUMENT_TAIL = '"w":[1,2,3,"tail"],"u":{"z":null}'
    private static final String RETAINED_DOCUMENT = '{"x":1,"v":' + LITERAL + ',"w":[' + LITERAL + ',"tail"],' + LITERAL + ':{}}'
    private static final int LEADING_SPACES = 5000

    def "a span taken before the cursor moves keeps the interval and the mapping after several tokens and after finish"() {
        given:
        def bytes = utf8Bytes('{"x":1,"v":' + LITERAL + ',' + LONG_DOCUMENT_TAIL + '}')
        def reader = JsonReader.open(bytes, ROOMY)
        def cursor = reader.cursor()
        def span = advanceToLiteral(cursor, JsonToken.STRING)
        def start = span.sourceStart()
        def end = span.sourceEnd()

        when:
        def advanced = 0
        while (cursor.next()) {
            advanced++
        }
        def result = reader.finish()

        then:
        verifyAll {
            advanced >= 5
            result == ACCEPTED
            start == 11L
            span.sourceStart() == 11L
            span.sourceEnd() == 40L
            end == 40L
            observedMapping(span, 11L) == expectedMapping()
        }
    }

    def "the online cursor and the replay of a retained value give the same spans and the same mapping for every string and member name"() {
        given:
        def online = JsonReader.open(utf8Bytes(RETAINED_DOCUMENT), ROOMY).cursor()
        def retaining = JsonReader.open(utf8Bytes(RETAINED_DOCUMENT), ROOMY).cursor()
        retaining.next()
        def range = retaining.retainValue()

        when:
        def onlineSpans = spansOf(online)
        def replaySpans = spansOf(range.cursor())

        then:
        verifyAll {
            onlineSpans.size() == 7
            replaySpans.size() == onlineSpans.size()
            replaySpans == onlineSpans
            onlineSpans.collect { it[2] }.toSet().size() == onlineSpans.size()
        }
    }

    def "a span holds the very Bytes instance the caller passed to the reader"() {
        given:
        def bytes = utf8Bytes('{"x":1,"v":' + LITERAL + '}')

        when:
        def span = advanceToLiteral(JsonReader.open(bytes, ROOMY).cursor(), JsonToken.STRING)

        then:
        span.@source.is(bytes)
    }

    def "a literal after more than one input chunk and a literal whose characters straddle chunk boundaries keep exact offsets and mapping"() {
        given:
        def document = '[' + (' ' * LEADING_SPACES) + LITERAL + ']'
        def bytes = utf8Bytes(document)
        def fromChunks = JsonReader.fromChunks(RecordingChunkSource.splitEvery(bytes.toArray(), chunkSize), bytes, ROOMY)
        def opened = JsonReader.open(bytes, ROOMY)

        when:
        def chunkedSpan = advanceToLiteral(fromChunks.cursor(), JsonToken.STRING)
        def openedSpan = advanceToLiteral(opened.cursor(), JsonToken.STRING)

        then:
        verifyAll {
            chunkedSpan.sourceStart() == LEADING_SPACES + 1L
            chunkedSpan.sourceEnd() == LEADING_SPACES + 1L + LITERAL_BYTE_LENGTH
            observedMapping(chunkedSpan, LEADING_SPACES + 1L) == expectedMapping()
            openedSpan.sourceStart() == LEADING_SPACES + 1L
            openedSpan.sourceEnd() == LEADING_SPACES + 1L + LITERAL_BYTE_LENGTH
            observedMapping(openedSpan, LEADING_SPACES + 1L) == expectedMapping()
        }

        where:
        chunkSize << [1, 2, 3, 7]
    }

    def "a root string at offset zero and a string that is the first row of a retained range have spans in the replay"() {
        given:
        def cursor = JsonReader.open(utf8Bytes(LITERAL), ROOMY).cursor()
        cursor.next()
        def range = cursor.retainValue()
        def replay = range.cursor()

        when:
        replay.next()
        def span = replay.stringSpan()

        then:
        verifyAll {
            span != null
            span.sourceStart() == 0L
            span.sourceEnd() == LITERAL_BYTE_LENGTH
            observedMapping(span, 0L) == expectedMapping()
        }
    }

    def "a literal with a two byte character at its end maps its last offsets"() {
        given:
        def cursor = JsonReader.open(utf8Bytes('["aé"]'), ROOMY).cursor()
        cursor.next()
        cursor.next()

        when:
        def span = cursor.stringSpan()

        then:
        verifyAll {
            span.sourceStart() == 1L
            span.sourceEnd() == 6L
            span.decodedCodePointAt(2L) == OptionalLong.of(0L)
            span.decodedCodePointAt(3L) == OptionalLong.of(1L)
            span.decodedCodePointAt(4L) == OptionalLong.empty()
            span.decodedCodePointAt(5L) == OptionalLong.of(2L)
        }
    }

    def "stringSpan is null on a fresh online cursor and on a fresh replay cursor before the first next, and does not throw"() {
        given:
        def online = JsonReader.open(utf8Bytes('["a"]'), ROOMY).cursor()
        def retaining = JsonReader.open(utf8Bytes('["a"]'), ROOMY).cursor()
        retaining.next()
        def replay = retaining.retainValue().cursor()

        expect:
        verifyAll {
            online.stringSpan() == null
            replay.stringSpan() == null
        }
    }

    def "after skipValue over a subtree with strings the closing token has no span and the following member name has one"() {
        given:
        def cursor = JsonReader.open(utf8Bytes('{"a":["x","y",{"k":"v"}],"b":"z"}'), ROOMY).cursor()
        cursor.next()
        cursor.next()
        cursor.next()

        when:
        def skipped = cursor.skipValue()
        def onCloser = cursor.stringSpan()
        cursor.next()
        def onNextName = cursor.stringSpan()

        then:
        verifyAll {
            skipped
            cursor.token() == JsonToken.MEMBER_NAME
            onCloser == null
            onNextName != null
            onNextName.sourceStart() == 25L
            onNextName.sourceEnd() == 28L
        }
    }

    def "a replay has no span on its non-string tokens and one on every string and member name"() {
        given:
        def cursor = JsonReader.open(utf8Bytes('{"a":[1,true,false,null,"s"],"b":{}}'), ROOMY).cursor()
        cursor.next()
        def replay = cursor.retainValue().cursor()

        when:
        def seen = []
        while (replay.next()) {
            seen << [replay.token(), replay.stringSpan() != null]
        }

        then:
        seen == [
            [JsonToken.START_OBJECT, false], [JsonToken.MEMBER_NAME, true], [JsonToken.START_ARRAY, false],
            [JsonToken.NUMBER, false], [JsonToken.TRUE, false], [JsonToken.FALSE, false], [JsonToken.NULL, false],
            [JsonToken.STRING, true], [JsonToken.END_ARRAY, false], [JsonToken.MEMBER_NAME, true],
            [JsonToken.START_OBJECT, false], [JsonToken.END_OBJECT, false], [JsonToken.END_OBJECT, false]
        ]
    }

    def "a nested retainValue taken from a replay gives the same spans as the online read of the same tokens"() {
        given:
        def document = '{"x":1,"v":[' + LITERAL + ',{' + LITERAL + ':' + LITERAL + '}]}'
        def online = spansOf(JsonReader.open(utf8Bytes(document), ROOMY).cursor())
        def retaining = JsonReader.open(utf8Bytes(document), ROOMY).cursor()
        retaining.next()
        def outer = retaining.retainValue().cursor()
        outer.next()
        while (outer.token() != JsonToken.START_ARRAY) {
            outer.next()
        }

        when:
        def nested = spansOf(outer.retainValue().cursor())

        then:
        verifyAll {
            nested.size() == 3
            nested == online.findAll { it[2] >= 12L }
        }
    }
}
