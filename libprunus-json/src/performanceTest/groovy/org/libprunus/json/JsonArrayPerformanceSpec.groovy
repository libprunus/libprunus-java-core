package org.libprunus.json

import static org.libprunus.json.fixture.AllocationProbe.allocatedByHashCode
import static org.libprunus.json.fixture.AllocationProbe.allocatedBytes
import static org.libprunus.json.fixture.AllocationProbe.allocationOf
import static org.libprunus.json.fixture.AllocationProbe.allocationProbeIsLive
import static org.libprunus.json.fixture.JsonTreeFixture.arrayDag
import static org.libprunus.json.fixture.JsonTreeFixture.arrayNonAdjacentDag
import static org.libprunus.json.fixture.JsonTreeFixture.cachedHash
import static org.libprunus.json.fixture.JsonTreeFixture.cachedHashIsZero
import static org.libprunus.json.fixture.SnapshotAllocationProbe.allocationWithExtraCopy
import static org.libprunus.json.fixture.SnapshotAllocationProbe.wideMutableSource

import org.libprunus.json.fixture.JsonTreeFixture
import spock.lang.Specification

class JsonArrayPerformanceSpec extends Specification {

    static final int UNUSED_CONTAINER_COUNT = 1_000
    static final long CONSTRUCTION_ALLOCATION_LIMIT = 1_024_000L

    def setup() {
        assert allocationProbeIsLive()
    }

    def "hashing a forty-level adjacent shared-subtree array caches each distinct node's hash and a second call allocates nothing"() {
        given:
        def graph = arrayDag(new JsonString('bottom'))
        def nodes = distinctNodes(graph)
        assert nodes.size() == JsonTreeFixture.SHARED_DEPTH
        assert nodes.every { cachedHash(it) == 0 && !cachedHashIsZero(it) }

        when:
        def hash = graph.hashCode()
        def allocatedBySecondCall = allocatedByHashCode(graph)

        then:
        verifyAll {
            nodes.every { cachedHash(it) != 0 && !cachedHashIsZero(it) && cachedHash(it) == it.elements().hashCode() }
            hash == cachedHash(graph)
            allocatedBySecondCall == 0
        }
    }

    def "hashing a forty-level non-adjacent shared-subtree array caches each distinct node's hash and a second call allocates nothing"() {
        given:
        def graph = arrayNonAdjacentDag(new JsonString('bottom'))
        def nodes = distinctNodes(graph)
        assert nodes.size() == JsonTreeFixture.SHARED_DEPTH
        assert nodes.every { cachedHash(it) == 0 && !cachedHashIsZero(it) }

        when:
        def hash = graph.hashCode()
        def allocatedBySecondCall = allocatedByHashCode(graph)

        then:
        verifyAll {
            nodes.every { cachedHash(it) != 0 && !cachedHashIsZero(it) && cachedHash(it) == it.elements().hashCode() }
            hash == cachedHash(graph)
            allocatedBySecondCall == 0
        }
    }

    private static List distinctNodes(def top) {
        def nodes = []
        def node = top
        while (node instanceof JsonArray) {
            nodes << node
            node = node.elements()[0]
        }
        nodes
    }

    def "constructing 1,000 unused arrays allocates below 1,024,000 bytes and wide construction stays below an extra snapshot copy"() {
        given:
        def source = [JsonNull.NULL]
        def containers = new JsonArray[UNUSED_CONTAINER_COUNT]
        def wideSource = wideMutableSource(source[0])
        def measureConstruction = { List<JsonValue> entries, JsonArray[] target ->
            def before = allocatedBytes()
            for (int index = 0; index < target.length; index++) {
                target[index] = new JsonArray(entries)
            }
            allocatedBytes() - before
        }
        measureConstruction(source, new JsonArray[UNUSED_CONTAINER_COUNT])

        when:
        def allocated = measureConstruction(source, containers)
        def wideAllocation = allocationOf { new JsonArray(wideSource) }
        def extraCopyAllocation = allocationWithExtraCopy(wideSource)

        then:
        verifyAll {
            allocated > 0
            allocated < CONSTRUCTION_ALLOCATION_LIMIT
            wideAllocation < extraCopyAllocation
        }
    }
}
