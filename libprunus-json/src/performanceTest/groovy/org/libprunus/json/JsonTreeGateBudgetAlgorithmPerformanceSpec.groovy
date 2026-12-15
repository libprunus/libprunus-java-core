package org.libprunus.json

import static org.libprunus.json.fixture.AllocationProbe.allocationOf
import static org.libprunus.json.fixture.AllocationProbe.allocationProbeIsLive
import static org.libprunus.json.fixture.JsonTreeFixture.controlTree
import static org.libprunus.json.fixture.JsonTreeGateFixture.arrayOf
import static org.libprunus.json.fixture.JsonTreeGateFixture.limits
import static org.libprunus.json.fixture.JsonTreeGateFixture.number
import static org.libprunus.json.fixture.JsonTreeGateFixture.repeated
import static org.libprunus.json.fixture.JsonTreeGateFixture.text

import spock.lang.Specification

class JsonTreeGateBudgetAlgorithmPerformanceSpec extends Specification {

    static final long BUDGET = 1_000L
    static final int SMALL_TAIL_LENGTH = 500_000
    static final int HUGE_TAIL_LENGTH = 4_000_000
    static final int FEW_SIBLING_COUNT = 10_000
    static final int WIDE_SIBLING_COUNT = 300_000
    static final long ALLOCATION_GROWTH_TOLERANCE = 16_384L
    static final long CONTROL_GROWTH_MINIMUM = 1_048_576L
    static final int SAMPLE_RUNS = 5
    static final int WARM_UP_RUNS = 5

    def setup() {
        assert allocationProbeIsLive()
    }

    def "check allocates the same for a small and a huge string tail after the length stop while a full scan does not"() {
        given:
        def smallTree = controlTree(BUDGET - 10, repeated('b', SMALL_TAIL_LENGTH), [])
        def hugeTree = controlTree(BUDGET - 10, repeated('b', HUGE_TAIL_LENGTH), [])
        def smallTail = repeated('b', SMALL_TAIL_LENGTH)
        def hugeTail = repeated('b', HUGE_TAIL_LENGTH)

        when:
        warmUp(smallTree, limits(BUDGET))
        long smallAllocation = allocationOf(0, SAMPLE_RUNS) { JsonTreeGate.check(smallTree, limits(BUDGET), []) }
        long hugeAllocation = allocationOf(0, SAMPLE_RUNS) { JsonTreeGate.check(hugeTree, limits(BUDGET), []) }
        long smallControl = allocationOf(0, SAMPLE_RUNS) { fullScan(smallTail) }
        long hugeControl = allocationOf(0, SAMPLE_RUNS) { fullScan(hugeTail) }
        def smallResult = JsonTreeGate.check(smallTree, limits(BUDGET), [])
        def hugeResult = JsonTreeGate.check(hugeTree, limits(BUDGET), [])

        then:
        verifyAll {
            smallResult instanceof JsonTreeResult.Rejected
            hugeResult instanceof JsonTreeResult.Rejected
            smallResult.kind() == JsonTreeResult.Kind.TEXT_LENGTH
            hugeResult.kind() == JsonTreeResult.Kind.TEXT_LENGTH
            hugeAllocation - smallAllocation <= ALLOCATION_GROWTH_TOLERANCE
            hugeControl - smallControl >= CONTROL_GROWTH_MINIMUM
        }
    }

    def "check allocates the same for few and many siblings after the length stop while a full walk does not"() {
        given:
        def fewSiblings = siblingNumbers(FEW_SIBLING_COUNT)
        def manySiblings = siblingNumbers(WIDE_SIBLING_COUNT)
        def stopText = text(repeated('a', (int) BUDGET))
        def fewTree = arrayOf(stopText, new JsonArray(fewSiblings))
        def manyTree = arrayOf(stopText, new JsonArray(manySiblings))

        when:
        warmUp(fewTree, limits(BUDGET))
        long fewAllocation = allocationOf(0, SAMPLE_RUNS) { JsonTreeGate.check(fewTree, limits(BUDGET), []) }
        long manyAllocation = allocationOf(0, SAMPLE_RUNS) { JsonTreeGate.check(manyTree, limits(BUDGET), []) }
        long fewControl = allocationOf(0, SAMPLE_RUNS) { fullWalk(fewSiblings) }
        long manyControl = allocationOf(0, SAMPLE_RUNS) { fullWalk(manySiblings) }
        def fewResult = JsonTreeGate.check(fewTree, limits(BUDGET), [])
        def manyResult = JsonTreeGate.check(manyTree, limits(BUDGET), [])

        then:
        verifyAll {
            fewResult instanceof JsonTreeResult.Rejected
            manyResult instanceof JsonTreeResult.Rejected
            fewResult.kind() == JsonTreeResult.Kind.TEXT_LENGTH
            manyResult.kind() == JsonTreeResult.Kind.TEXT_LENGTH
            manyAllocation - fewAllocation <= ALLOCATION_GROWTH_TOLERANCE
            manyControl - fewControl >= CONTROL_GROWTH_MINIMUM
        }
    }

    private static List<JsonValue> siblingNumbers(int count) {
        def numbers = new ArrayList<JsonValue>(count)
        for (int index = 0; index < count; index++) {
            numbers << number('1')
        }
        numbers
    }

    private static int fullScan(String tail) {
        tail.codePoints().toArray().length
    }

    private static int fullWalk(List<JsonValue> siblings) {
        new ArrayList<JsonValue>(siblings).size()
    }

    private static void warmUp(JsonValue tree, JsonLimits limits) {
        for (int run = 0; run < WARM_UP_RUNS; run++) {
            JsonTreeGate.check(tree, limits, [])
        }
    }
}
