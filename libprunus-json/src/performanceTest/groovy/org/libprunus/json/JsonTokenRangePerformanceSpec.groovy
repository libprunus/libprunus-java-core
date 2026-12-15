package org.libprunus.json

import static org.libprunus.json.fixture.AllocationProbe.allocationOf
import static org.libprunus.json.fixture.AllocationProbe.allocationProbeIsLive
import static org.libprunus.json.fixture.JsonReaderFixture.RETAINED_BUDGET
import static org.libprunus.json.fixture.JsonReaderFixture.drain
import static org.libprunus.json.fixture.JsonReaderFixture.observe
import static org.libprunus.json.fixture.JsonReaderFixture.open
import static org.libprunus.json.fixture.JsonReaderFixture.retainElements

import spock.lang.Specification

class JsonTokenRangePerformanceSpec extends Specification {

    def "skipping the retained container in a replay lands on its closer for any size and allocates independently of the size, unlike a full replay"() {
        given:
        assert allocationProbeIsLive()
        def small = replayAtOpener(1000)
        def large = replayAtOpener(16000)
        def fullSmall = retainElements(1000)
        def fullLarge = retainElements(16000)

        when:
        def smallGrowth = allocationOf { small.cursor().with { next(); next(); skipValue() } }
        def largeGrowth = allocationOf { large.cursor().with { next(); next(); skipValue() } }
        def smallCloser = replayCloser(small)
        def largeCloser = replayCloser(large)
        def fullGrowth = allocationOf { drain(fullLarge.cursor()) } - allocationOf { drain(fullSmall.cursor()) }

        then:
        verifyAll {
            smallCloser.token == JsonToken.END_ARRAY
            largeCloser.token == JsonToken.END_ARRAY
            largeCloser.column == 2L * 16000 + 2L
            largeGrowth - smallGrowth <= ALLOCATION_GROWTH_TOLERANCE
            fullGrowth > 4 * ALLOCATION_GROWTH_TOLERANCE
        }
    }

    private static final long ALLOCATION_GROWTH_TOLERANCE = 1024L

    private static JsonTokenRange replayAtOpener(int count) {
        def cursor = open('[[' + ('0,' * (count - 1)) + '0]]', new JsonLimits(RETAINED_BUDGET, 4)).cursor()
        cursor.next()
        cursor.retainValue()
    }

    private static def replayCloser(JsonTokenRange range) {
        def replay = range.cursor()
        2.times { replay.next() }
        replay.skipValue()
        observe(replay)
    }
}
