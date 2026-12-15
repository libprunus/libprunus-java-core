package org.libprunus.ai.routing

import static org.libprunus.ai.routing.fixture.RoutingTestData.bytes

import spock.lang.Specification

class CachePartitionSpec extends Specification {
    def "cache partition preserves opaque binary content and renders only its type"() {
        given:
        byte[] supplied = [0, -1, 13, 0]
        def original = bytes(supplied)

        when:
        def partition = CachePartition.of(original)
        supplied[1] = 12

        then:
        partition.value().toArray().toList() == [0, -1, 13, 0]
        partition.toString() == 'CachePartition'
    }

    def "cache partition equality depends only on byte order and length for #sample"() {
        given:
        def reference = CachePartition.of(bytes([0, -1, 13] as byte[]))

        when:
        def other = CachePartition.of(bytes(contents as byte[], 64))

        then:
        (reference == other) == equal
        !equal || reference.hashCode() == other.hashCode()

        where:
        sample         | contents       || equal
        'same bytes'   | [0, -1, 13]    || true
        'changed byte' | [0, -1, 12]    || false
        'reordering'   | [0, 13, -1]    || false
        'shorter'      | [0, -1]        || false
        'longer'       | [0, -1, 13, 0] || false
    }
}
