package org.libprunus.json

import static org.libprunus.json.fixture.JsonCharacterFaults.byteRows
import static org.libprunus.json.fixture.JsonCharacterFaults.escapeOf
import static org.libprunus.json.fixture.JsonCharacterFaults.escapeRows
import static org.libprunus.json.fixture.JsonCharacterFaults.unsigned
import static org.libprunus.json.fixture.JsonReaderFixture.ENCODING_CHUNK_SIZES
import static org.libprunus.json.fixture.JsonReaderFixture.ROOMY
import static org.libprunus.json.fixture.JsonReaderFixture.bytesOf
import static org.libprunus.json.fixture.JsonReaderFixture.concat
import static org.libprunus.json.fixture.JsonReaderFixture.drain
import static org.libprunus.json.fixture.JsonReaderFixture.open
import static org.libprunus.json.fixture.JsonReaderFixture.rejection
import static org.libprunus.json.fixture.JsonReaderFixture.tokensOf
import static org.libprunus.json.fixture.JsonReaderFixture.utf8

import spock.lang.Specification

class JsonReaderIntegrationSpec extends Specification {

    private enum Placement {
        KEY,
        VALUE
    }

    private static final JsonReadResult ACCEPTED = new JsonReadResult.Accepted()
    private static final String BYTE_ORDER_MARK = Character.toString(0xFEFF)
    private static final byte[] BYTE_ORDER_MARK_BYTES = unsigned(0xEF, 0xBB, 0xBF)
    private static final int CHAIN_DEPTH = 256
    private static final JsonLimits CHAIN_LIMITS = new JsonLimits(2_000L, CHAIN_DEPTH)
    private static final int SMALL_CHUNK = 8
    private static final int EXACT_BUDGET = 16

    def "a document without a leading byte order mark forms its root and one with it is refused with no token"() {
        given:
        def plain = open(utf8('{}'))
        def marked = open(concat(BYTE_ORDER_MARK_BYTES, utf8('{}')))

        when:
        def plainSeen = drain(plain.cursor())
        def markedCursor = marked.cursor()
        def markedAdvanced = markedCursor.next()
        def rejected = rejection(marked.finish())

        then:
        verifyAll {
            tokensOf(plainSeen) == [JsonToken.START_OBJECT, JsonToken.END_OBJECT]
            plain.finish() == ACCEPTED
            !markedAdvanced
            rejected.kind() == JsonFailure.JSON_SYNTAX
            rejected.position() == new LineColumn(1L, 1L)
        }
    }

    def "a byte order mark inside a string is content whether written raw or escaped"() {
        given:
        def raw = open(concat(utf8('["'), BYTE_ORDER_MARK_BYTES, utf8('"]')))
        def escaped = open('["' + escapeOf(0xFEFF) + '"]')

        when:
        def rawSeen = drain(raw.cursor())
        def escapedSeen = drain(escaped.cursor())

        then:
        verifyAll {
            rawSeen[1].text == BYTE_ORDER_MARK
            escapedSeen[1].text == BYTE_ORDER_MARK
            raw.finish() == ACCEPTED
            escaped.finish() == ACCEPTED
        }
    }

    def "the #scenario bytes are decoded as UTF-8 and refused as #kind at #line:#column with no successful product, in #chunkSize byte chunks"() {
        given:
        def reader = JsonReader.fromChunks(RecordingChunkSource.splitEvery(content, chunkSize), bytesOf(content), ROOMY)
        def cursor = reader.cursor()

        when:
        def seen = drain(cursor)
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            rejected.kind() == kind
            rejected.position() == new LineColumn(line, column)
            if (expectedPrefix.isEmpty()) {
                assert seen.isEmpty()
            } else {
                assert seen.size() == expectedPrefix.size()
                assert seen.collect { [it.token, new LineColumn(it.line, it.column)] } == expectedPrefix
            }
        }

        where:
        [scenario, content, kind, line, column, expectedPrefix, chunkSize] << encodingRows()
    }

    def "a raw NUL inside a valid string is a syntax error at the NUL"() {
        given:
        def reader = open(concat(utf8('{"a":"x'), unsigned(0x00), utf8('y"}')))

        when:
        drain(reader.cursor())
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            rejected.kind() == JsonFailure.JSON_SYNTAX
            rejected.position() == new LineColumn(1L, 8L)
        }
    }

    def "an escaped NUL in a name and in a value is content"() {
        given:
        def escaped = open('{"' + escapeOf(0) + '":"' + escapeOf(0) + '"}')

        when:
        def seen = drain(escaped.cursor())

        then:
        verifyAll {
            seen[1].text == '\u0000'
            seen[2].text == '\u0000'
            escaped.finish() == ACCEPTED
        }
    }

    def "legal numerals #literal reach the cursor with their original spelling"() {
        given:
        def reader = open('[' + literal + ']')

        when:
        def seen = drain(reader.cursor())

        then:
        verifyAll {
            seen[1].text == literal
            reader.finish() == ACCEPTED
        }

        where:
        literal << ['0', '-0', '1.0', '1e0', '1E+30', '1e9999999999', '-0.5e-9999999999']
    }

    def "the lexical failure #scenario is refused as syntax before any tree exists"() {
        given:
        def reader = open(text)

        when:
        drain(reader.cursor())
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            rejected.kind() == JsonFailure.JSON_SYNTAX
            rejected.position() == new LineColumn(1L, column)
        }

        where:
        scenario                   | text          || column
        'a leading zero'           | '[01]'        || 2L
        'a leading plus'           | '[+1]'        || 3L
        'a lone fraction point'    | '[1.]'        || 3L
        'a missing integer part'   | '[.5]'        || 2L
        'a lone minus sign'        | '[-]'         || 3L
        'an incomplete exponent'   | '[1e]'        || 3L
        'a hexadecimal numeral'    | '[0x10]'      || 3L
        'a non numeric literal'    | '[Infinity]'  || 9L
        'a trailing array comma'   | '[1,]'        || 4L
        'a trailing object comma'  | '{"a":1,}'    || 8L
        'an unquoted name'         | '{a:1}'       || 2L
        'a single quoted name'     | "{'a':1}"     || 2L
        'a block comment'          | '[1/*c*/]'    || 3L
        'a line comment'           | '[1] // c'    || 5L
        'a second root'            | '{} {}'       || 4L
    }

    def "the valid control #row.name read through the key and the value position yields its character"() {
        given:
        def content = documentAt(placement, carrier)
        def reader = open(content)

        when:
        def seen = drain(reader.cursor())
        def target = seen.find { it.token == tokenAt(placement) }

        then:
        verifyAll {
            target.text == expected
            reader.finish() == ACCEPTED
        }

        where:
        [row, placement, carrier, expected] << carrierControls()
    }

    def "the faulty #row.name written as #column at the #placement is refused as #kind at its original position with no later token delivered"() {
        given:
        def content = documentAt(placement, carrier)
        def reader = open(content)

        when:
        def seen = drain(reader.cursor())
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            rejected.kind() == kind
            rejected.position() == new LineColumn(1L, columnAt(placement))
            tokensOf(seen) == tokensBefore(placement)
        }

        where:
        [row, placement, column, carrier, kind] << faultyCarriers()
    }

    def "the faulty #row.name written as #column inside a skipped or retained subtree is still refused at its original position"() {
        given:
        def content = bytesOf(concat(utf8('{"skip":["'), carrier, utf8('"],"after":1}')))
        def skipReader = JsonReader.open(content, ROOMY)
        def retainReader = JsonReader.open(content, ROOMY)
        def skipCursor = skipReader.cursor()
        def retainCursor = retainReader.cursor()
        3.times {
            skipCursor.next()
            retainCursor.next()
        }

        when:
        def skipped = skipCursor.skipValue()
        def range = retainCursor.retainValue()
        def skipRejected = rejection(skipReader.finish())
        def retainRejected = rejection(retainReader.finish())

        then:
        verifyAll {
            !skipped
            range == null
            skipRejected.kind() == kind
            retainRejected.kind() == kind
            skipRejected.position() == new LineColumn(1L, 11L)
            retainRejected.position() == new LineColumn(1L, 11L)
        }

        where:
        [row, column, carrier, kind] << skippedCarriers()
    }

    def "an illegal continuation byte stops all decoding while the same position with a legal character reads the later chunk"() {
        given:
        def body = utf8('body"}')
        def prefix = utf8('{"k":"')
        def faultyFirstChunk = concat(prefix, unsigned(0xE2, 0x28, 0xA1))
        def legalFirstChunk = concat(prefix, unsigned(0xE2, 0x82, 0xAC))
        def faulty = RecordingChunkSource.of([faultyFirstChunk, body])
        def legal = RecordingChunkSource.of([legalFirstChunk, body])
        def faultyReader = JsonReader.fromChunks(faulty, bytesOf(concat(faultyFirstChunk, body)), ROOMY)
        def legalReader = JsonReader.fromChunks(legal, bytesOf(concat(legalFirstChunk, body)), ROOMY)

        when:
        drain(legalReader.cursor())
        drain(faultyReader.cursor())
        def rejected = rejection(faultyReader.finish())

        then:
        verifyAll {
            legalReader.finish() == ACCEPTED
            legal.bytesReturned() == 9 + body.length
            rejected.kind() == JsonFailure.INVALID_UTF8
            rejected.position() == new LineColumn(1L, 7L)
            faulty.readCalls() == 1
            faulty.bytesReturned() == 9
        }
    }

    def "an illegal continuation byte in a later chunk than its lead is an encoding failure at the lead"() {
        given:
        def content = concat(utf8('{"k":"'), *leadChunks, *continuationChunks)
        def reader = JsonReader.fromChunks(
                RecordingChunkSource.of([concat(utf8('{"k":"'), *leadChunks), concat(*continuationChunks)]),
                bytesOf(content), ROOMY)

        when:
        drain(reader.cursor())
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            rejected.kind() == JsonFailure.INVALID_UTF8
            rejected.position() == new LineColumn(1L, 7L)
        }

        where:
        leadChunks                                | continuationChunks
        [unsigned(0xE2)]                          | [unsigned(0x28, 0xA1), utf8('"}')]
        [unsigned(0xE2, 0x82)]                    | [unsigned(0x28), utf8('"}')]
        [unsigned(0xF0, 0x9F, 0x98)]              | [unsigned(0x28), utf8('"}')]
    }

    def "a truncated character at the end is an encoding failure at its start rather than a syntax failure"() {
        given:
        def content = concat(utf8('{"k":"'), Arrays.copyOf(utf8('😀'), 3))
        def reader = JsonReader.fromChunks(RecordingChunkSource.splitEvery(content, 2), bytesOf(content), ROOMY)

        when:
        drain(reader.cursor())
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            rejected.kind() == JsonFailure.INVALID_UTF8
            rejected.position() == new LineColumn(1L, 7L)
        }
    }

    def "for #scenario the first confirmed cause wins and a boundary reached first supplies its own"() {
        given:
        def reader = JsonReader.fromChunks(RecordingChunkSource.splitEvery(content, 2), bytesOf(content), limits)

        when:
        drain(reader.cursor())
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            rejected.kind() == kind
            rejected.position() == new LineColumn(1L, column)
        }

        where:
        scenario                             | content                                       | limits                 | kind                      | column
        'syntax error then bad encoding'     | concat(utf8('[1,,'), unsigned(0xE2, 0x28))    | ROOMY                  | JsonFailure.JSON_SYNTAX   | 4L
        'syntax error then over the budget'  | utf8('[1,,2,3,4]')                            | new JsonLimits(5L, 4)  | JsonFailure.JSON_SYNTAX   | 4L
        'valid prefix then bad encoding'     | concat(utf8('[1,2,'), unsigned(0xC1, 0x81))   | ROOMY                  | JsonFailure.INVALID_UTF8  | 6L
        'valid prefix then over the budget'  | utf8('[1,2,3,4]')                             | new JsonLimits(5L, 4)  | JsonFailure.TEXT_LENGTH   | 6L
    }

    def "a document of exactly the budget is accepted alone, and one more code point and a long suffix are not fetched beyond one chunk less one byte"() {
        given:
        def document = utf8('[' + ('0,' * 6) + '0 ]')
        assert document.length == EXACT_BUDGET
        def firstHalf = Arrays.copyOfRange(document, 0, SMALL_CHUNK)
        def secondHalf = Arrays.copyOfRange(document, SMALL_CHUNK, document.length)
        def alone = JsonReader.fromChunks(RecordingChunkSource.of([firstHalf, secondHalf]), bytesOf(document), new JsonLimits(EXACT_BUDGET, 2))
        def endless = Collections.nCopies(1000, utf8('x' * SMALL_CHUNK))
        def sourceChunks = [firstHalf, secondHalf, utf8(' ')] + endless
        def sourceContent = concat(*sourceChunks)
        def source = new RecordingChunkSource(sourceChunks.iterator())
        def reader = JsonReader.fromChunks(source, bytesOf(sourceContent), new JsonLimits(EXACT_BUDGET, 2))

        when:
        drain(alone.cursor())
        drain(reader.cursor())
        def rejected = rejection(reader.finish())
        def allowed = document.length + 1 + (SMALL_CHUNK - 1)

        then:
        verifyAll {
            alone.finish() == ACCEPTED
            rejected.kind() == JsonFailure.TEXT_LENGTH
            rejected.position() == new LineColumn(1L, EXACT_BUDGET + 1L)
            source.bytesReturned() <= allowed
        }
    }

    def "a chain of #scenario is accepted at the depth bound and one more empty array is refused at the first refused opener"() {
        given:
        def openers = '[' * CHAIN_DEPTH
        def closers = ']' * CHAIN_DEPTH
        def reader = open(openers + leaf + closers, CHAIN_LIMITS)
        def refusedReader = open(openers + '[]' + closers, CHAIN_LIMITS)
        int acceptedTokens = 2 * CHAIN_DEPTH + leafTokens

        when:
        def seen = drain(reader.cursor())
        def refusedSeen = drain(refusedReader.cursor())
        def rejected = rejection(refusedReader.finish())

        then:
        verifyAll {
            seen.size() == acceptedTokens
            reader.finish() == ACCEPTED
            refusedSeen.size() == CHAIN_DEPTH
            rejected.kind() == JsonFailure.NESTING_DEPTH
            rejected.position() == new LineColumn(1L, CHAIN_DEPTH + 1L)
        }

        where:
        scenario                    | leaf || leafTokens
        'empty arrays'              | ''   || 0
        'arrays ending in a scalar' | '0'  || 1
    }

    def "a scalar root is accepted under the same depth bound as the chain"() {
        given:
        def reader = open('0', CHAIN_LIMITS)

        when:
        def seen = drain(reader.cursor())

        then:
        verifyAll {
            tokensOf(seen) == [JsonToken.NUMBER]
            reader.finish() == ACCEPTED
        }
    }

    private static List<List<Object>> encodingRows() {
        def objectOpener = [[JsonToken.START_OBJECT, new LineColumn(1L, 1L)]]
        List<List<Object>> rows = [
            ['UTF-16LE without a mark', unsigned(0x7B, 0x00, 0x7D, 0x00), JsonFailure.JSON_SYNTAX, 1L, 2L, objectOpener],
            ['UTF-16BE without a mark', unsigned(0x00, 0x7B, 0x00, 0x7D), JsonFailure.JSON_SYNTAX, 1L, 1L, []],
            ['UTF-32LE without a mark', unsigned(0x7B, 0, 0, 0, 0x7D, 0, 0, 0), JsonFailure.JSON_SYNTAX, 1L, 2L, objectOpener],
            ['UTF-32BE without a mark', unsigned(0, 0, 0, 0x7B, 0, 0, 0, 0x7D), JsonFailure.JSON_SYNTAX, 1L, 1L, []],
            ['UTF-16LE with a mark', unsigned(0xFF, 0xFE, 0x7B, 0x00, 0x7D, 0x00), JsonFailure.INVALID_UTF8, 1L, 1L, []],
            ['UTF-16BE with a mark', unsigned(0xFE, 0xFF, 0x00, 0x7B, 0x00, 0x7D), JsonFailure.INVALID_UTF8, 1L, 1L, []],
            ['UTF-32LE with a mark', unsigned(0xFF, 0xFE, 0, 0, 0x7B, 0, 0, 0, 0x7D, 0, 0, 0), JsonFailure.INVALID_UTF8, 1L, 1L, []],
            ['UTF-32BE with a mark', unsigned(0, 0, 0xFE, 0xFF, 0, 0, 0, 0x7B, 0, 0, 0, 0x7D), JsonFailure.JSON_SYNTAX, 1L, 1L, []]
        ]
        [rows, ENCODING_CHUNK_SIZES].combinations().collect { row, chunkSize -> row + [chunkSize] }
    }

    private static byte[] valueDocument(byte[] carrier) {
        concat(utf8('{"k":"'), carrier, utf8('"}'))
    }

    private static byte[] keyDocument(byte[] carrier) {
        concat(utf8('{"'), carrier, utf8('":1}'))
    }

    private static byte[] documentAt(Placement placement, byte[] carrier) {
        switch (placement) {
            case Placement.KEY:
                return keyDocument(carrier)
            case Placement.VALUE:
                return valueDocument(carrier)
        }
    }

    private static JsonToken tokenAt(Placement placement) {
        switch (placement) {
            case Placement.KEY:
                return JsonToken.MEMBER_NAME
            case Placement.VALUE:
                return JsonToken.STRING
        }
    }

    private static long columnAt(Placement placement) {
        switch (placement) {
            case Placement.KEY:
                return 3L
            case Placement.VALUE:
                return 7L
        }
    }

    private static List<JsonToken> tokensBefore(Placement placement) {
        switch (placement) {
            case Placement.KEY:
                return [JsonToken.START_OBJECT]
            case Placement.VALUE:
                return [JsonToken.START_OBJECT, JsonToken.MEMBER_NAME]
        }
    }

    private static List<List<Object>> carrierControls() {
        def rows = []
        byteRows().each { row ->
            Placement.values().each { placement ->
                rows << [row, placement, row.controlBytes, new String(row.controlBytes, 'UTF-8')]
            }
        }
        escapeRows().each { row ->
            Placement.values().each { placement ->
                rows << [row, placement, utf8(row.controlEscape), row.controlProgramText]
            }
        }
        rows
    }

    private static List<List<Object>> faultyCarriers() {
        def rows = []
        byteRows().each { row ->
            Placement.values().each { placement -> rows << [row, placement, 'bytes', row.bytes, row.byteKind] }
        }
        escapeRows().each { row ->
            Placement.values().each { placement -> rows << [row, placement, 'an escape', utf8(row.escape), row.textKind] }
        }
        rows
    }

    private static List<List<Object>> skippedCarriers() {
        def rows = []
        byteRows().each { row -> rows << [row, 'bytes', row.bytes, row.byteKind] }
        escapeRows().each { row -> rows << [row, 'an escape', utf8(row.escape), row.textKind] }
        rows
    }
}
