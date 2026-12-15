package org.libprunus.core.bytes

import static org.libprunus.core.bytes.fixture.AllocationProbe.allocatedBytes
import static org.libprunus.core.bytes.fixture.AllocationProbe.allocationProbeIsLive

import org.libprunus.core.bytes.fixture.BytesFixture
import org.libprunus.core.text.Utf8
import spock.lang.Isolated
import spock.lang.Specification

@Isolated
class BytesBuilderPerformanceSpec extends Specification {

    static final int LARGE_CONTENT_SIZE = 16_777_216
    static final int APPEND_CHUNK_SIZE = 65_536
    static final long SEAL_ALLOCATION_LIMIT = 65_536L
    static final int LARGE_HINT = 4_194_304
    static final int SMALL_HINT = 4
    static final String MIXED_WIDTH_UNIT = 'aé€😀'
    static final int MIXED_WIDTH_UNIT_BYTES = 10
    static final int TEXT_UNIT_COUNT = 100_000
    static final int TEXT_PAYLOAD_BYTES = MIXED_WIDTH_UNIT_BYTES * TEXT_UNIT_COUNT
    static final long TEMPORARY_ALLOCATION_LIMIT = 16_384L

    def setup() {
        assert allocationProbeIsLive()
    }

    def "sealing a large builder hands over its storage and allocates far below one full copy"() {
        given:
        def sealAndMeasure = { BytesBuilder candidate ->
            long before = allocatedBytes()
            Bytes sealed = candidate.seal()
            long allocated = allocatedBytes() - before
            [sealed, allocated]
        }
        def chunk = BytesFixture.patterned(APPEND_CHUNK_SIZE)
        def warmUpBuilder = BytesBuilder.withCapacityHint(chunk.length)
        warmUpBuilder.append(chunk, 0, chunk.length)
        sealAndMeasure(warmUpBuilder)

        def builder = BytesBuilder.withCapacityHint(SMALL_HINT)
        for (int index = 0; index < LARGE_CONTENT_SIZE.intdiv(APPEND_CHUNK_SIZE); index++) {
            builder.append(chunk, 0, chunk.length)
        }

        when:
        def (sealed, allocated) = sealAndMeasure(builder)

        then:
        verifyAll {
            sealed.size() == LARGE_CONTENT_SIZE
            allocated < SEAL_ALLOCATION_LIMIT
            allocated < LARGE_CONTENT_SIZE
        }
    }

    def "a large capacity hint sizes the first allocation so that content within it triggers no further allocation"() {
        given:
        def builder = BytesBuilder.withCapacityHint(LARGE_HINT)
        def chunk = BytesFixture.patterned(APPEND_CHUNK_SIZE)
        builder.append(chunk, 0, chunk.length)
        def before = allocatedBytes()

        when:
        for (int index = 1; index < LARGE_HINT.intdiv(APPEND_CHUNK_SIZE); index++) {
            builder.append(chunk, 0, chunk.length)
        }
        def allocated = allocatedBytes() - before
        def size = builder.size()

        then:
        size == LARGE_HINT
        allocated < LARGE_HINT.intdiv(4)
    }

    def "a length-prefixed text into reserved space allocates nothing in proportion to its payload"() {
        given:
        def text = MIXED_WIDTH_UNIT.repeat(TEXT_UNIT_COUNT)
        def warmUp = BytesBuilder.withCapacityHint(MIXED_WIDTH_UNIT_BYTES * 16 + Integer.BYTES)
        warmUp.appendLengthPrefixedUtf8(MIXED_WIDTH_UNIT.repeat(16))
        def builder = BytesBuilder.withCapacityHint(TEXT_PAYLOAD_BYTES + Integer.BYTES)
        def before = allocatedBytes()

        when:
        def result = builder.appendLengthPrefixedUtf8(text)
        def allocated = allocatedBytes() - before

        then:
        verifyAll {
            result == Utf8.Complete.INSTANCE
            builder.size() == TEXT_PAYLOAD_BYTES + Integer.BYTES
            allocated < TEMPORARY_ALLOCATION_LIMIT
        }
    }

    def "a length-prefixed text into an empty builder allocates about one payload"() {
        given:
        def text = MIXED_WIDTH_UNIT.repeat(TEXT_UNIT_COUNT)
        def warmUp = BytesBuilder.withCapacityHint(0)
        warmUp.appendLengthPrefixedUtf8(MIXED_WIDTH_UNIT.repeat(16))
        def builder = BytesBuilder.withCapacityHint(0)
        def before = allocatedBytes()

        when:
        def result = builder.appendLengthPrefixedUtf8(text)
        def allocated = allocatedBytes() - before

        then:
        verifyAll {
            result == Utf8.Complete.INSTANCE
            builder.size() == TEXT_PAYLOAD_BYTES + Integer.BYTES
            allocated < TEXT_PAYLOAD_BYTES + TEMPORARY_ALLOCATION_LIMIT
        }
    }
}
