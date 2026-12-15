package org.libprunus.json

import static org.libprunus.json.fixture.JsonCharacterFaults.unsigned
import static org.libprunus.json.fixture.JsonReaderFixture.deliverAll

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import spock.lang.Specification

class Utf8ReaderAlgorithmSpec extends Specification {

    private static final JsonLimits ROOMY_BUDGET = new JsonLimits(10_000L, 8)
    private static final int CHUNK_BYTES = 4096
    private static final int END_OF_INPUT = -1
    private static final List<Integer> SECOND_BYTES = [0x00, 0x7F, 0x80, 0x8F, 0x90, 0x9F, 0xA0, 0xBF, 0xC0, 0xFF]
    private static final List<Integer> LATER_BYTES = [0x00, 0x7F, 0x80, 0xBF, 0xC0, 0xFF]
    private static final String SUPPLEMENTARY = new String(Character.toChars(0x1F600))

    private static String strictDecode(byte[] bytes) {
        def decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
        try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (CharacterCodingException ignored) {
            null
        }
    }

    private static Utf8Reader readerOf(byte[] bytes) {
        new Utf8Reader(RecordingChunkSource.of([bytes]), ROOMY_BUDGET, new ReadOrigins())
    }

    private static int nominalLength(int lead) {
        lead >= 0xF0 ? 4 : lead >= 0xE0 ? 3 : 2
    }

    def "a zero length request returns zero without reading the source or changing the state"() {
        given:
        def source = RecordingChunkSource.of([unsigned(0x61)])
        def reader = new Utf8Reader(source, ROOMY_BUDGET, new ReadOrigins())

        when:
        def count = reader.read(new char[4], 2, 0)

        then:
        verifyAll {
            count == 0
            source.readCalls() == 0
            deliverAll(reader, 4) == 'a'
        }
    }

    def "a window outside the target is refused before anything is read"() {
        given:
        def source = RecordingChunkSource.of([unsigned(0x61)])
        def reader = new Utf8Reader(source, ROOMY_BUDGET, new ReadOrigins())

        when:
        reader.read(new char[4], offset, length)

        then:
        thrown(IndexOutOfBoundsException)
        source.readCalls() == 0

        where:
        offset | length
        -1     | 1
        0      | -1
        3      | 2
        5      | 0
    }

    def "a closed reader refuses a read of any length with IOException and reads nothing from its source"() {
        given:
        def source = RecordingChunkSource.of([unsigned(0x61, 0x62)])
        def reader = new Utf8Reader(source, ROOMY_BUDGET, new ReadOrigins())
        reader.close()

        when:
        reader.read(new char[4], 0, length)

        then:
        def failure = thrown(IOException)
        verifyAll {
            failure.message == 'reader is closed'
            source.readCalls() == 0
            !reader.endDelivered()
        }

        where:
        length << [0, 4]
    }

    def "closing drops the pending low surrogate of a half delivered supplementary character"() {
        given:
        def reader = readerOf(SUPPLEMENTARY.getBytes(StandardCharsets.UTF_8))
        char[] target = new char[1]
        reader.read(target, 0, 1)
        assert reader.@pendingLowSurrogate == Character.lowSurrogate(0x1F600)

        when:
        reader.close()

        then:
        verifyAll {
            target[0] == Character.highSurrogate(0x1F600)
            reader.@pendingLowSurrogate == (char) 0
        }
    }

    def "a source that reports a chunk length of #returned is refused as out of range"() {
        given:
        def reader = new Utf8Reader({ byte[] target -> returned } as Utf8ChunkSource, ROOMY_BUDGET, new ReadOrigins())

        when:
        reader.read(new char[4], 0, 4)

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'chunk length is out of range'
            reader.boundary() == null
        }

        where:
        returned << [-1, CHUNK_BYTES + 1]
    }

    def "a source that fills the whole chunk array exactly is accepted"() {
        given:
        def reader = new Utf8Reader({ byte[] target ->
            Arrays.fill(target, (byte) 0x61)
            target.length
        } as Utf8ChunkSource, new JsonLimits(CHUNK_BYTES, 8), new ReadOrigins())
        char[] target = new char[CHUNK_BYTES]

        when:
        def count = reader.read(target, 0, CHUNK_BYTES)

        then:
        verifyAll {
            count == CHUNK_BYTES
            target.every { it == (char) 'a' }
            reader.boundary() == null
        }
    }

    def "DEL is a one byte character and not the start of a multi byte one"() {
        given:
        def reader = readerOf(unsigned(0x7F, 0x61))

        expect:
        deliverAll(reader, 8) == '\u007Fa'
        reader.boundary() == null
    }

    def "the source is released once the end of the input has been reached"() {
        given:
        def reader = readerOf(unsigned(0x61))
        assert reader.@stage.getClass().simpleName == 'Open'

        when:
        deliverAll(reader, 8)

        then:
        verifyAll {
            reader.endDelivered()
            reader.@stage.getClass().simpleName != 'Open'
        }
    }

    def "a source that reports zero bytes ends the input, even if bytes follow"() {
        given:
        def reader = new Utf8Reader({ byte[] target -> 0 } as Utf8ChunkSource, ROOMY_BUDGET, new ReadOrigins())

        when:
        def count = reader.read(new char[4], 0, 4)

        then:
        verifyAll {
            count == END_OF_INPUT
            reader.boundary() == null
            reader.endDelivered()
        }
    }

    def "a lead byte and second byte of #lead and #second decode exactly as a strict UTF-8 decoder does"() {
        given:
        byte[] bytes = [lead, second] + [0x80] * (nominalLength(lead) - 2)
        def expected = strictDecode(bytes as byte[])
        def reader = readerOf(bytes as byte[])

        when:
        def delivered = deliverAll(reader, 8)

        then:
        verifyAll {
            delivered == (expected ?: '')
            reader.boundary() == (expected == null ? new ReadFault(JsonFailure.INVALID_UTF8, 0L) : null)
        }

        where:
        [lead, second] << [(0x80..0xFF).toList(), SECOND_BYTES].combinations()
    }

    def "a multi byte character whose last byte is #later after #prefix decodes exactly as a strict UTF-8 decoder does"() {
        given:
        byte[] bytes = (prefix + [later]) as byte[]
        def expected = strictDecode(bytes)
        def reader = readerOf(bytes)

        when:
        def delivered = deliverAll(reader, 8)

        then:
        verifyAll {
            delivered == (expected ?: '')
            reader.boundary() == (expected == null ? new ReadFault(JsonFailure.INVALID_UTF8, 0L) : null)
        }

        where:
        [prefix, later] << [[[0xE1, 0x80], [0xE0, 0xA0], [0xED, 0x9F], [0xF0, 0x90, 0x80], [0xF4, 0x8F, 0x80], [0xF1, 0x80, 0x80]],
                            LATER_BYTES].combinations()
    }

    def "a character cut short after #present of its bytes is invalid at its start"() {
        given:
        def reader = readerOf(unsigned(*([0x61] + full.take(present))))

        when:
        def delivered = deliverAll(reader, 8)

        then:
        verifyAll {
            delivered == 'a'
            reader.boundary() == new ReadFault(JsonFailure.INVALID_UTF8, 1L)
        }

        where:
        full                     | present
        [0xC3, 0xA9]             | 1
        [0xE2, 0x82, 0xAC]       | 1
        [0xE2, 0x82, 0xAC]       | 2
        [0xF0, 0x9F, 0x98, 0x80] | 1
        [0xF0, 0x9F, 0x98, 0x80] | 2
        [0xF0, 0x9F, 0x98, 0x80] | 3
    }
}
