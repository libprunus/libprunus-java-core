package org.libprunus.json

import static org.libprunus.json.fixture.AllocationProbe.allocationOf
import static org.libprunus.json.fixture.AllocationProbe.allocationProbeIsLive
import static org.libprunus.json.fixture.JsonCharacterFaults.unsigned
import static org.libprunus.json.fixture.JsonReaderFixture.concat
import static org.libprunus.json.fixture.JsonReaderFixture.deliverAll
import static org.libprunus.json.fixture.JsonReaderFixture.utf8

import spock.lang.Specification

class Utf8ReaderPerformanceSpec extends Specification {

    private static final String EMOJI = '😀'

    def "the allocation after a latched fault does not grow with the body behind it, while a decoded legal body and a full scan do"() {
        given:
        assert allocationProbeIsLive()
        def faultSmall = concat(utf8('ab'), unsigned(0xE2, 0x28, 0xA1), utf8(EMOJI * 250))
        def faultLarge = concat(utf8('ab'), unsigned(0xE2, 0x28, 0xA1), utf8(EMOJI * 1000))
        def legalSmall = concat(utf8('ab'), unsigned(0xE2, 0x82, 0xAC), utf8(EMOJI * 250))
        def legalLarge = concat(utf8('ab'), unsigned(0xE2, 0x82, 0xAC), utf8(EMOJI * 1000))

        def expectedFault = new ReadFault(JsonFailure.INVALID_UTF8, 2L)
        assert consume(faultSmall) == expectedFault
        assert consume(faultLarge) == expectedFault

        when:
        def faultGrowth = allocationOf { consume(faultLarge) } - allocationOf { consume(faultSmall) }
        def legalGrowth = allocationOf { consume(legalLarge) } - allocationOf { consume(legalSmall) }
        def scanGrowth = allocationOf { new String(legalLarge, 'UTF-8').toCharArray() } -
                allocationOf { new String(legalSmall, 'UTF-8').toCharArray() }

        then:
        verifyAll {
            faultGrowth <= ALLOCATION_GROWTH_TOLERANCE
            legalGrowth > 4 * ALLOCATION_GROWTH_TOLERANCE
            scanGrowth > 4 * ALLOCATION_GROWTH_TOLERANCE
        }
    }

    private static final long ALLOCATION_GROWTH_TOLERANCE = 1024L

    private static ReadFault consume(byte[] content) {
        def reader = new Utf8Reader(RecordingChunkSource.of([content]), new JsonLimits(100_000L, 1), new ReadOrigins())
        deliverAll(reader, 8192)
        reader.boundary()
    }
}
