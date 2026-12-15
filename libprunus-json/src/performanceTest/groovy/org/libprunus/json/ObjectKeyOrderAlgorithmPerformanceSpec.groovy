package org.libprunus.json

import static org.libprunus.json.fixture.AllocationProbe.allocationOf
import static org.libprunus.json.fixture.AllocationProbe.allocationProbeIsLive
import static org.libprunus.json.fixture.JsonWritingFixture.wideReversedObject

import spock.lang.Specification

class ObjectKeyOrderAlgorithmPerformanceSpec extends Specification {

    static final int BASE_WIDTH = 1_024
    static final int CONTROL_WIDTH = 512
    static final long ALLOCATION_TOLERANCE = 1_024L
    static final int WARM_UP_RUNS = 50
    static final int SAMPLE_RUNS = 5
    static final int REFERENCE_PROBE_LENGTH = 1_000

    def setup() {
        assert allocationProbeIsLive()
    }

    def "a warmed sort allocates working space linear in the key count, between one and three reference arrays, at widths #width"() {
        given:
        def object = wideReversedObject(width)
        def referenceBytes = referenceBytes()

        when:
        def sortAllocation = allocationOf(WARM_UP_RUNS, SAMPLE_RUNS) { ObjectKeyOrder.sort(object) }

        then:
        verifyAll {
            sortAllocation >= (long) width * referenceBytes
            sortAllocation <= 3L * width * referenceBytes + ALLOCATION_TOLERANCE
        }

        where:
        width << [BASE_WIDTH, BASE_WIDTH + 1, 2 * BASE_WIDTH]
    }

    def "the sort allocation grows linearly with the added keys between widths n, n plus one and twice n"() {
        given:
        def narrow = wideReversedObject(BASE_WIDTH)
        def next = wideReversedObject(BASE_WIDTH + 1)
        def twiceWide = wideReversedObject(2 * BASE_WIDTH)
        def referenceBytes = referenceBytes()

        when:
        def narrowAllocation = allocationOf(WARM_UP_RUNS, SAMPLE_RUNS) { ObjectKeyOrder.sort(narrow) }
        def nextAllocation = allocationOf(WARM_UP_RUNS, SAMPLE_RUNS) { ObjectKeyOrder.sort(next) }
        def twiceAllocation = allocationOf(WARM_UP_RUNS, SAMPLE_RUNS) { ObjectKeyOrder.sort(twiceWide) }

        then:
        verifyAll {
            nextAllocation - narrowAllocation <= 3L * referenceBytes + ALLOCATION_TOLERANCE
            twiceAllocation - narrowAllocation >= (long) BASE_WIDTH * referenceBytes - ALLOCATION_TOLERANCE
            twiceAllocation - narrowAllocation <= 3L * BASE_WIDTH * referenceBytes + ALLOCATION_TOLERANCE
        }
    }

    def "the warmed allocation probe detects a second reference array made by a sort"() {
        given:
        def object = wideReversedObject(BASE_WIDTH)
        def referenceBytes = referenceBytes()

        when:
        def sortAllocation = allocationOf(WARM_UP_RUNS, SAMPLE_RUNS) { ObjectKeyOrder.sort(object) }
        def doubledAllocation = allocationOf(WARM_UP_RUNS, SAMPLE_RUNS) {
            ObjectKeyOrder.sort(object)
            new Object[BASE_WIDTH]
        }

        then:
        doubledAllocation - sortAllocation >= (long) BASE_WIDTH * referenceBytes - ALLOCATION_TOLERANCE
    }

    def "the allocation measurement tells a quadratic slot reservation from a linear one"() {
        when:
        def narrowAllocation = allocationOf(WARM_UP_RUNS, SAMPLE_RUNS) { new Object[CONTROL_WIDTH * CONTROL_WIDTH] }
        def doubleAllocation = allocationOf(WARM_UP_RUNS, SAMPLE_RUNS) { new Object[4 * CONTROL_WIDTH * CONTROL_WIDTH] }

        then:
        doubleAllocation - narrowAllocation > 2L * referenceBytes() * CONTROL_WIDTH + ALLOCATION_TOLERANCE
    }

    def "a warmed canonical write of reversed objects stays within a few reference arrays per width"() {
        given:
        def object = wideReversedObject(width)

        when:
        def allocation = allocationOf(WARM_UP_RUNS, SAMPLE_RUNS) { writeDigestOnly(object) }

        then:
        allocation <= 3L * referenceBytes() * width + 4L * ALLOCATION_TOLERANCE

        where:
        width << [BASE_WIDTH, 2 * BASE_WIDTH]
    }

    private static long referenceBytes() {
        def empty = allocationOf(WARM_UP_RUNS, SAMPLE_RUNS) { new Object[0] }
        def probe = allocationOf(WARM_UP_RUNS, SAMPLE_RUNS) { new Object[REFERENCE_PROBE_LENGTH] }
        (probe - empty).intdiv(REFERENCE_PROBE_LENGTH)
    }

    private static void writeDigestOnly(JsonObject object) {
        JsonWriter.canonical(object, JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS, JsonOutput.digestOnly(Sha256Sink.open()))
    }
}
