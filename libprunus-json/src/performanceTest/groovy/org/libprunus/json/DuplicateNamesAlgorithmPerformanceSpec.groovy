package org.libprunus.json

import static org.libprunus.json.fixture.AllocationProbe.allocationOf
import static org.libprunus.json.fixture.AllocationProbe.allocationProbeIsLive
import static org.libprunus.json.fixture.AllocationProbe.minimumSample
import static org.libprunus.json.fixture.HashCollisionFixture.collidingNames
import static org.libprunus.json.fixture.HashCollisionFixture.objectText
import static org.libprunus.json.fixture.HashCollisionFixture.quadraticDuplicateScan
import static org.libprunus.json.fixture.JsonReaderFixture.open
import static org.libprunus.json.fixture.JsonTreeFixture.floodTree
import static org.libprunus.json.fixture.JsonTreeGateFixture.ROOMY_LENGTH
import static org.libprunus.json.fixture.JsonTreeGateFixture.limits

import spock.lang.Specification

class DuplicateNamesAlgorithmPerformanceSpec extends Specification {

    private static final int SMALL_BLOCKS = 11
    private static final int LARGE_BLOCKS = 12
    private static final double LINEAR_GROWTH_LIMIT = 2.5d
    private static final double QUADRATIC_GROWTH_MINIMUM = 3.5d
    private static final JsonLimits FLOOD_LIMITS = new JsonLimits(ROOMY_LENGTH, 4)

    def setup() {
        assert allocationProbeIsLive()
    }

    private static JsonReadResult readThrough(String text) {
        def reader = open(text, FLOOD_LIMITS)
        def cursor = reader.cursor()
        while (cursor.next()) {}
        reader.finish()
    }

    def "a set that scans every earlier name per insertion grows by about four times when the flood doubles"() {
        given:
        def smallNames = collidingNames(SMALL_BLOCKS) + collidingNames(SMALL_BLOCKS).take(1)
        def largeNames = collidingNames(LARGE_BLOCKS) + collidingNames(LARGE_BLOCKS).take(1)

        when:
        def small = allocationOf { quadraticDuplicateScan(smallNames) }
        def large = allocationOf { quadraticDuplicateScan(largeNames) }

        then:
        verifyAll {
            quadraticDuplicateScan(smallNames) == 1
            large / (double) small >= QUADRATIC_GROWTH_MINIMUM
        }
    }

    def "the duplicate work set accepts every colliding name once, refuses each repeat, and its allocation grows linearly when the flood doubles"() {
        given:
        def smallNames = collidingNames(SMALL_BLOCKS)
        def largeNames = collidingNames(LARGE_BLOCKS)

        when:
        def smallAdds = addAll(smallNames)
        def largeAdds = addAll(largeNames)
        def smallRepeats = addTwice(smallNames)
        def small = allocationOf { addAll(smallNames) }
        def large = allocationOf { addAll(largeNames) }

        then:
        verifyAll {
            smallAdds.every()
            largeAdds.every()
            smallAdds.size() == smallNames.size()
            largeAdds.size() == largeNames.size()
            smallRepeats.every { !it }
            smallRepeats.size() == smallNames.size()
            large / (double) small <= LINEAR_GROWTH_LIMIT
        }
    }

    def "the reader accepts both colliding-name objects and its allocation grows linearly when the flood doubles"() {
        given:
        def smallText = objectText(collidingNames(SMALL_BLOCKS))
        def largeText = objectText(collidingNames(LARGE_BLOCKS))

        when:
        def small = minimumSample { readThrough(smallText) }
        def large = minimumSample { readThrough(largeText) }

        then:
        verifyAll {
            small.result() == new JsonReadResult.Accepted()
            large.result() == new JsonReadResult.Accepted()
            large.allocatedBytes() / (double) small.allocatedBytes() <= LINEAR_GROWTH_LIMIT
        }
    }

    def "the tree gate accepts an object of colliding names and its allocation grows linearly when the flood doubles"() {
        given:
        def smallTree = floodTree(collidingNames(SMALL_BLOCKS))
        def largeTree = floodTree(collidingNames(LARGE_BLOCKS))
        def smallResult = JsonTreeGate.check(smallTree, limits(ROOMY_LENGTH), [])

        when:
        def small = allocationOf { JsonTreeGate.check(smallTree, limits(ROOMY_LENGTH), []) }
        def large = allocationOf { JsonTreeGate.check(largeTree, limits(ROOMY_LENGTH), []) }
        def largeResult = JsonTreeGate.check(largeTree, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            smallResult instanceof JsonTreeResult.Accepted
            largeResult instanceof JsonTreeResult.Accepted
            large / (double) small <= LINEAR_GROWTH_LIMIT
        }
    }

    private static List<Boolean> addAll(List<String> names) {
        def workSet = new DuplicateNames()
        workSet.pushObject()
        names.collect { workSet.add(it) }
    }

    private static List<Boolean> addTwice(List<String> names) {
        def workSet = new DuplicateNames()
        workSet.pushObject()
        names.each { workSet.add(it) }
        names.collect { workSet.add(it) }
    }
}
