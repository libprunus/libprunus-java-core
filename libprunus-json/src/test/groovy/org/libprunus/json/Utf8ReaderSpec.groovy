package org.libprunus.json

import static org.libprunus.json.fixture.JsonCharacterFaults.byteRows
import static org.libprunus.json.fixture.JsonCharacterFaults.unsigned
import static org.libprunus.json.fixture.JsonReaderFixture.concat
import static org.libprunus.json.fixture.JsonReaderFixture.deliverAll
import static org.libprunus.json.fixture.JsonReaderFixture.utf8

import java.nio.charset.StandardCharsets
import spock.lang.Specification

class Utf8ReaderSpec extends Specification {

    private static final int DECODER_ARRAY_BYTES = 4096
    private static final int SMALL_CHUNK = 8
    private static final String MIXED = 'aé€😀b'
    private static final JsonLimits ROOMY_BUDGET = new JsonLimits(10_000L, 8)
    private static final String EMOJI = '😀'

    def "reading mixed width text delivers it in full for request size #requestLength and chunk size #chunkSize"() {
        given:
        def source = RecordingChunkSource.splitEvery(utf8(MIXED), chunkSize)
        def reader = new Utf8Reader(source, ROOMY_BUDGET, new ReadOrigins())

        when:
        def delivered = deliverAll(reader, requestLength)

        then:
        verifyAll {
            delivered == MIXED
            reader.boundary() == null
            source.targetLengths.every { it == DECODER_ARRAY_BYTES }
        }

        where:
        [requestLength, chunkSize] << [[1, 2, 3, 8192], [1, 2, 3, 4096]].combinations()
    }

    def "reading into an offset writes only the requested window of the target"() {
        given:
        def reader = new Utf8Reader(RecordingChunkSource.of([utf8('xyz')]), ROOMY_BUDGET, new ReadOrigins())
        char[] target = '-----------'.toCharArray()

        when:
        int count = reader.read(target, 4, 3)

        then:
        verifyAll {
            count == 3
            new String(target) == '----xyz----'
        }
    }

    def "a four byte character split at byte #splitIndex is one code point within a budget of one"() {
        given:
        def reader = new Utf8Reader(RecordingChunkSource.splitAt(utf8(EMOJI), splitIndex), new JsonLimits(1L, 1), new ReadOrigins())

        when:
        def delivered = deliverAll(reader, 8192)

        then:
        verifyAll {
            delivered == EMOJI
            reader.boundary() == null
        }

        where:
        splitIndex << [1, 2, 3]
    }

    def "requesting one unit at a time splits a supplementary character without a second read or charge"() {
        given:
        def source = RecordingChunkSource.of([utf8(EMOJI)])
        def reader = new Utf8Reader(source, new JsonLimits(1L, 1), new ReadOrigins())
        char[] target = new char[1]

        when:
        def firstCount = reader.read(target, 0, 1)
        def high = target[0]
        def secondCount = reader.read(target, 0, 1)
        def low = target[0]
        def positiveReads = source.returnedCounts.findAll { it > 0 }.size()

        then:
        verifyAll {
            firstCount == 1
            secondCount == 1
            high == EMOJI.charAt(0)
            low == EMOJI.charAt(1)
            positiveReads == 1
            reader.boundary() == null
        }
    }

    def "delivering exactly the budget of #scenario ends cleanly and one more valid scalar is a text length boundary"() {
        given:
        def exactSource = RecordingChunkSource.of([utf8(exact)])
        def exactReader = new Utf8Reader(exactSource, new JsonLimits(budget, 1), new ReadOrigins())
        def overReader = new Utf8Reader(RecordingChunkSource.of([utf8(exact + extra)]), new JsonLimits(budget, 1), new ReadOrigins())

        when:
        def exactDelivered = deliverAll(exactReader, 8192)
        def overDelivered = deliverAll(overReader, 8192)

        then:
        verifyAll {
            exactDelivered == exact
            exactReader.boundary() == null
            overDelivered == exact
            overReader.boundary() == new ReadFault(JsonFailure.TEXT_LENGTH, exact.length() as long)
        }

        where:
        scenario                 | budget | exact        | extra
        'ascii'                  | 3L     | 'abc'        | 'd'
        'supplementary scalars'  | 4L     | EMOJI * 4    | EMOJI
        'mixed widths'           | 4L     | 'aé€😀' | 'b'
    }

    def "a truncated four byte character cut after #kept bytes ends as invalid UTF-8 at its start once the end is reported"() {
        given:
        byte[] truncated = concat(utf8('ab'), Arrays.copyOf(utf8(EMOJI), kept))
        def source = RecordingChunkSource.of([truncated])
        def reader = new Utf8Reader(source, ROOMY_BUDGET, new ReadOrigins())

        when:
        def delivered = deliverAll(reader, 8192)

        then:
        verifyAll {
            delivered == 'ab'
            reader.boundary() == new ReadFault(JsonFailure.INVALID_UTF8, 2L)
            source.returnedCounts.last() == 0
        }

        where:
        kept << [1, 2, 3]
    }

    def "a truncated character delivered in one byte chunks ends as invalid UTF-8 at its start"() {
        given:
        def reader = new Utf8Reader(RecordingChunkSource.splitEvery(Arrays.copyOf(utf8(EMOJI), 3), 1), ROOMY_BUDGET, new ReadOrigins())

        when:
        def delivered = deliverAll(reader, 8192)

        then:
        verifyAll {
            delivered == ''
            reader.boundary() == new ReadFault(JsonFailure.INVALID_UTF8, 0L)
        }
    }

    def "the invalid carrier #row.name after a valid prefix delivers only the prefix and latches invalid UTF-8 at its start"() {
        given:
        def source = RecordingChunkSource.of([concat(utf8('ab'), row.bytes, utf8('cd'))])
        def reader = new Utf8Reader(source, ROOMY_BUDGET, new ReadOrigins())

        when:
        def delivered = deliverAll(reader, 8192)

        then:
        verifyAll {
            delivered == 'ab'
            reader.boundary() == new ReadFault(JsonFailure.INVALID_UTF8, 2L)
            reader.read(new char[4], 0, 4) == -1
        }

        where:
        row << byteRows().findAll { it.byteKind == JsonFailure.INVALID_UTF8 }
    }

    def "the control of #row.name decodes to its character with no boundary"() {
        given:
        def prefix = 'ab'
        def suffix = 'cd'
        def expected = prefix + new String(row.controlBytes, StandardCharsets.UTF_8) + suffix
        def content = concat(utf8(prefix), row.controlBytes, utf8(suffix))
        def reader = new Utf8Reader(RecordingChunkSource.of([content]), ROOMY_BUDGET, new ReadOrigins())

        when:
        def delivered = deliverAll(reader, 8192)

        then:
        verifyAll {
            delivered == expected
            reader.boundary() == null
        }

        where:
        row << byteRows()
    }

    def "a noncharacter encoded as #row.name is delivered untouched because the decoder only checks encoding"() {
        given:
        def reader = new Utf8Reader(RecordingChunkSource.of([row.bytes]), ROOMY_BUDGET, new ReadOrigins())

        when:
        def delivered = deliverAll(reader, 8192)

        then:
        verifyAll {
            delivered == row.programText
            reader.boundary() == null
        }

        where:
        row << byteRows().findAll { it.byteKind == JsonFailure.NONCHARACTER }
    }

    def "a raw NUL and a byte order mark are delivered as characters and each counts as one code point"() {
        given:
        def nulAndMark = concat(unsigned(0x00), unsigned(0xEF, 0xBB, 0xBF))
        def reader = new Utf8Reader(RecordingChunkSource.of([nulAndMark]), new JsonLimits(2L, 1), new ReadOrigins())
        def overReader = new Utf8Reader(RecordingChunkSource.of([concat(nulAndMark, utf8('a'))]), new JsonLimits(2L, 1), new ReadOrigins())

        when:
        def delivered = deliverAll(reader, 8192)
        deliverAll(overReader, 8192)

        then:
        verifyAll {
            delivered == '\u0000' + Character.toString(0xFEFF)
            reader.boundary() == null
            overReader.boundary() == new ReadFault(JsonFailure.TEXT_LENGTH, 2L)
        }
    }

    def "after the first fault in chunk one no later chunk is read, and the control with a legal character reads them all"() {
        given:
        byte[] body = utf8('cd"}')
        def faulty = RecordingChunkSource.of([concat(utf8('ab'), unsigned(0xE2, 0x28, 0xA1)), body])
        def legal = RecordingChunkSource.of([concat(utf8('ab'), unsigned(0xE2, 0x82, 0xAC)), body])
        def faultyReader = new Utf8Reader(faulty, ROOMY_BUDGET, new ReadOrigins())
        def legalReader = new Utf8Reader(legal, ROOMY_BUDGET, new ReadOrigins())

        when:
        def legalDelivered = deliverAll(legalReader, 8192)
        def faultyDelivered = deliverAll(faultyReader, 8192)
        def afterwards = faultyReader.read(new char[8], 0, 8)

        then:
        verifyAll {
            legalDelivered == 'ab€cd"}'
            legal.bytesReturned() == 5 + body.length
            faultyDelivered == 'ab'
            afterwards == -1
            faulty.readCalls() == 1
            faulty.bytesReturned() == 5
        }
    }

    def "a fault before the budget is the boundary and a budget boundary before a fault hides the fault"() {
        given:
        def faultFirst = new Utf8Reader(RecordingChunkSource.of([concat(utf8('ab'), unsigned(0xC1, 0x81))]), new JsonLimits(3L, 1), new ReadOrigins())
        def budgetFirst = new Utf8Reader(RecordingChunkSource.of([concat(utf8('abc'), unsigned(0xC1, 0x81))]), new JsonLimits(2L, 1), new ReadOrigins())

        when:
        deliverAll(faultFirst, 8192)
        deliverAll(budgetFirst, 8192)

        then:
        verifyAll {
            faultFirst.boundary() == new ReadFault(JsonFailure.INVALID_UTF8, 2L)
            budgetFirst.boundary() == new ReadFault(JsonFailure.TEXT_LENGTH, 2L)
        }
    }

    def "a long suffix after a boundary is never fetched beyond the prefix, the boundary bytes and one chunk less one byte"() {
        given:
        def endlessSuffix = Collections.nCopies(1000, utf8('x' * SMALL_CHUNK)).iterator()
        def source = new RecordingChunkSource(chain(prefixAndBoundary, endlessSuffix))
        def reader = new Utf8Reader(source, new JsonLimits(budget, 1), new ReadOrigins())

        when:
        def delivered = deliverAll(reader, 8192)
        def allowed = prefixBytes + boundaryBytes + (SMALL_CHUNK - 1)

        then:
        verifyAll {
            delivered == expectedDelivered
            delivered.length() <= 2 * budget
            source.bytesReturned() >= prefixBytes + boundaryBytes
            source.bytesReturned() <= allowed
            reader.boundary().kind() == kind
        }

        where:
        prefixAndBoundary                                | budget | prefixBytes | boundaryBytes | expectedDelivered | kind
        [utf8('abcd'), utf8('e')]                        | 4L     | 4           | 1             | 'abcd'            | JsonFailure.TEXT_LENGTH
        [utf8(EMOJI * 3), utf8(EMOJI)]                   | 3L     | 12          | 4             | EMOJI * 3         | JsonFailure.TEXT_LENGTH
        [utf8('ab'), unsigned(0xE2, 0x28)]               | 9L     | 2           | 2             | 'ab'              | JsonFailure.INVALID_UTF8
    }

    def "the volume bound observer turns red when one more chunk is fetched after the boundary"() {
        given:
        def source = new RecordingChunkSource(chain([utf8('abcd'), utf8('e')], Collections.nCopies(10, utf8('x' * SMALL_CHUNK)).iterator()))
        def reader = new Utf8Reader(source, new JsonLimits(4L, 1), new ReadOrigins())
        deliverAll(reader, 8192)
        def allowed = 4 + 1 + (SMALL_CHUNK - 1)

        when:
        source.read(new byte[DECODER_ARRAY_BYTES])

        then:
        source.bytesReturned() > allowed
    }

    def "a fault latched in the first chunk leaves the result unchanged whatever follows it in the same chunk"() {
        given:
        def faulty = unsigned(0xE2, 0x28, 0xA1)

        when:
        def boundaries = [
            utf8(''), utf8('cd"}'), unsigned(0xC1, 0x81), utf8('x' * 3000), utf8(EMOJI * 500)
        ].collect { byte[] body ->
            def reader = new Utf8Reader(RecordingChunkSource.of([concat(utf8('ab'), faulty, body)]), new JsonLimits(10L, 1), new ReadOrigins())
            [deliverAll(reader, 8192), reader.boundary()]
        }

        then:
        boundaries.every { it == ['ab', new ReadFault(JsonFailure.INVALID_UTF8, 2L)] }
    }

    def "a character straddling the decoder's own input array is decoded whole"() {
        given:
        String text = 'a' * (DECODER_ARRAY_BYTES - 2) + EMOJI + 'b'
        def reader = new Utf8Reader(RecordingChunkSource.splitEvery(utf8(text), DECODER_ARRAY_BYTES), ROOMY_BUDGET_LARGE, new ReadOrigins())

        when:
        def delivered = deliverAll(reader, 8192)

        then:
        verifyAll {
            delivered == text
            reader.boundary() == null
        }
    }

    def "closing the reader after a full read changes neither the boundary nor the source reads"() {
        given:
        def source = RecordingChunkSource.of([concat(utf8('ab'), unsigned(0xC1, 0x81))])
        def reader = new Utf8Reader(source, ROOMY_BUDGET, new ReadOrigins())
        deliverAll(reader, 8192)
        def boundaryBefore = reader.boundary()
        def readsBefore = source.readCalls()

        when:
        reader.close()

        then:
        verifyAll {
            reader.boundary() == boundaryBefore
            source.readCalls() == readsBefore
        }
    }

    private static final JsonLimits ROOMY_BUDGET_LARGE = new JsonLimits(100_000L, 8)

    private static Iterator<byte[]> chain(List<byte[]> head, Iterator<byte[]> tail) {
        (head + tail.toList()).iterator()
    }
}
