package org.libprunus.json

import static org.libprunus.json.fixture.JsonReaderFixture.ROOMY
import static org.libprunus.json.fixture.JsonReaderFixture.open
import static org.libprunus.json.fixture.JsonReaderFixture.utf8
import static org.libprunus.json.fixture.JsonReaderFixture.utf8Bytes
import static org.libprunus.json.fixture.StringSpanFixture.LEGAL_OFFSETS
import static org.libprunus.json.fixture.StringSpanFixture.LITERAL_BYTE_LENGTH
import static org.libprunus.json.fixture.StringSpanFixture.PLACEMENTS
import static org.libprunus.json.fixture.StringSpanFixture.advanceToLiteral
import static org.libprunus.json.fixture.StringSpanFixture.documentOf
import static org.libprunus.json.fixture.StringSpanFixture.expectedAt
import static org.libprunus.json.fixture.StringSpanFixture.startOf

import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class JsonStringSpanSpec extends Specification {

    private static final Map<String, Bytes> DOCUMENT_BYTES = PLACEMENTS.collectEntries { placement ->
        [(placement.name): utf8Bytes(documentOf(placement))]
    }.asImmutable()

    def "sourceStart is the opening quote and sourceEnd the byte after the closing quote for #placement.name"() {
        given:
        def document = documentOf(placement)
        def bytes = utf8(document)
        def cursor = open(document).cursor()

        when:
        def span = advanceToLiteral(cursor, placement.token)

        then:
        verifyAll {
            span != null
            span.sourceStart() == startOf(placement)
            span.sourceEnd() == startOf(placement) + LITERAL_BYTE_LENGTH
            bytes[(int) span.sourceStart()] == (byte) 0x22
            bytes[(int) span.sourceEnd() - 1] == (byte) 0x22
            span.sourceEnd() - span.sourceStart() != 0
        }

        where:
        placement << PLACEMENTS
    }

    def "an offset #relative bytes after the opening quote of #placement.name maps to #count decoded code points before it"() {
        given:
        def cursor = JsonReader.open(DOCUMENT_BYTES[placement.name], ROOMY).cursor()
        def span = advanceToLiteral(cursor, placement.token)

        expect:
        span != null
        span.decodedCodePointAt(startOf(placement) + relative) == expectedAt(count)

        where:
        [placement, row] << [PLACEMENTS, LEGAL_OFFSETS].combinations()
        relative = row[0]
        count = row[1]
    }

    def "an empty literal has the closing quote as its only legal offset and it maps to zero"() {
        given:
        def cursor = open('["", 1]').cursor()
        cursor.next()
        cursor.next()

        when:
        def span = cursor.stringSpan()

        then:
        verifyAll {
            span != null
            span.sourceStart() == 1L
            span.sourceEnd() == 3L
            span.decodedCodePointAt(2L) == OptionalLong.of(0L)
        }
    }

    def "an offset outside the literal interior is refused for #placement.name at #scenario"() {
        given:
        def cursor = JsonReader.open(DOCUMENT_BYTES[placement.name], ROOMY).cursor()
        def span = advanceToLiteral(cursor, placement.token)
        def start = startOf(placement)

        when:
        span.decodedCodePointAt(start + shift)

        then:
        thrown(IllegalArgumentException)

        where:
        [placement, row] << [PLACEMENTS, [
            ['the opening quote', 0L],
            ['one before the opening quote', -1L],
            ['the byte after the closing quote', LITERAL_BYTE_LENGTH],
            ['one past the end', LITERAL_BYTE_LENGTH + 1],
            ['far beyond the input', 100_000L]
        ]].combinations()
        scenario = row[0]
        shift = row[1]
    }

    def "a negative absolute offset and the maximum long are refused"() {
        given:
        def span = advanceToLiteral(JsonReader.open(DOCUMENT_BYTES[PLACEMENTS[1].name], ROOMY).cursor(), JsonToken.STRING)

        when:
        span.decodedCodePointAt(offset)

        then:
        thrown(IllegalArgumentException)

        where:
        offset << [-1L, Long.MIN_VALUE, Long.MAX_VALUE]
    }

    def "stringSpan is absent on every token that is not a string or a member name and present on those that are"() {
        given:
        def cursor = open('{"a":[1,true,false,null,"s"],"b":{}}').cursor()

        when:
        def seen = []
        while (cursor.next()) {
            seen << [cursor.token(), cursor.stringSpan() != null]
        }

        then:
        seen == [
            [JsonToken.START_OBJECT, false], [JsonToken.MEMBER_NAME, true], [JsonToken.START_ARRAY, false],
            [JsonToken.NUMBER, false], [JsonToken.TRUE, false], [JsonToken.FALSE, false], [JsonToken.NULL, false],
            [JsonToken.STRING, true], [JsonToken.END_ARRAY, false], [JsonToken.MEMBER_NAME, true],
            [JsonToken.START_OBJECT, false], [JsonToken.END_OBJECT, false], [JsonToken.END_OBJECT, false]
        ]
    }
}
