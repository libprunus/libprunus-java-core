package org.libprunus.ai.routing

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withPartitionBytes
import static org.libprunus.ai.routing.fixture.RoutingTestData.bytes

import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class CachePartitionBoundsIntegrationSpec extends Specification {
    def "cache partition accepts the inclusive #profile byte ceiling"() {
        given:
        def content = specimen(cap)

        when:
        def partition = construction.invoke({ CachePartition.of(content) }, { CachePartition.of(content, bounds) })

        then:
        partition.value() == content

        where:
        profile   | construction                      | bounds                                            | cap
        'default' | ConstructionEntryPoint.DEFAULT    | ConstructionBounds.PROFILE                                              | 1_024
        'smaller' | ConstructionEntryPoint.CONFIGURED | withPartitionBytes(8)     | 8
        'larger'  | ConstructionEntryPoint.CONFIGURED | withPartitionBytes(1_025) | 1_025
    }

    def "cache partition refuses the first byte past the #profile ceiling"() {
        given:
        def content = specimen(count)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        construction.invoke({ CachePartition.of(content) }, { CachePartition.of(content, bounds) })

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Cache partition exceeds the byte limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'cache partition')

        cleanup:
        log?.close()

        where:
        profile   | construction                      | bounds                                            | count
        'default' | ConstructionEntryPoint.DEFAULT    | ConstructionBounds.PROFILE                                              | 1_025
        'smaller' | ConstructionEntryPoint.CONFIGURED | withPartitionBytes(8)     | 9
        'larger'  | ConstructionEntryPoint.CONFIGURED | withPartitionBytes(1_025) | 1_026
    }

    def "a smaller partition profile still refuses excess bytes after a larger profile accepts them"() {
        given:
        def smaller = withPartitionBytes(4)
        def content = specimen(5)
        def larger = withPartitionBytes(8)
        def accepted = CachePartition.of(content, larger)
        assert accepted == CachePartition.of(content)
        assert accepted.value() == content
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        CachePartition.of(content, smaller)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Cache partition exceeds the byte limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'cache partition')

        cleanup:
        log?.close()
    }

    private static Bytes specimen(int count) {
        byte[] content = new byte[count]
        content[count - 1] = (byte) 0xA5
        bytes(content)
    }


}
