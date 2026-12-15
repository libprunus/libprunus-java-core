package org.libprunus.json

import static org.libprunus.json.fixture.AllocationProbe.allocationProbeIsLive
import static org.libprunus.json.fixture.AllocationProbe.minimumSample
import static org.libprunus.json.fixture.JsonWritingFixture.wideReversedObject

import spock.lang.Specification

class JsonWriterBudgetPerformanceSpec extends Specification {

    static final int WIDE_OBJECT_WIDTH = 50_000
    static final long REFUSED_QUOTE_ALLOCATION_LIMIT = 65_536L
    private static final int WARM_UP_RUNS = 5
    private static final int SAMPLE_RUNS = 5

    def setup() {
        assert allocationProbeIsLive()
    }

    def "when the opener fits and the first member name quote exceeds the budget, refusal allocation stays bounded"() {
        given:
        def wide = wideReversedObject(WIDE_OBJECT_WIDTH)

        when:
        def refused = minimumSample(WARM_UP_RUNS, SAMPLE_RUNS) {
            JsonWriter.canonical(wide, 1L, JsonOutput.digestOnly(Sha256Sink.open()))
        }
        def accepted = minimumSample(WARM_UP_RUNS, SAMPLE_RUNS) {
            JsonWriter.canonical(wide, JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS, JsonOutput.digestOnly(Sha256Sink.open()))
        }

        then:
        verifyAll {
            refused.result() == new JsonWriteResult.Rejected(JsonWriteResult.Kind.TEXT_LENGTH)
            refused.allocatedBytes() < REFUSED_QUOTE_ALLOCATION_LIMIT
            accepted.result() == new JsonWriteResult.Digested()
            accepted.allocatedBytes() >= 4L * WIDE_OBJECT_WIDTH
        }
    }
}
