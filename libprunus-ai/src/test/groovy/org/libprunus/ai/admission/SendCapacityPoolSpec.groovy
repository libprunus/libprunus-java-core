package org.libprunus.ai.admission

import spock.lang.Specification

class SendCapacityPoolSpec extends Specification {

    def "capacity #capacity is refused before a pool can be created"() {
        when:
        SendCapacityPool.create(capacity)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'Capacity must be positive'
        }

        where:
        capacity << [0, -1]
    }

    def "closing the original reservation twice restores exactly its own capacity"() {
        given:
        def pool = SendCapacityPool.create(1)

        when:
        def original = pool.tryReserve().orElseThrow()
        def atCapacity = pool.tryReserve()
        original.close()
        def next = pool.tryReserve().orElseThrow()
        original.close()

        then:
        atCapacity.isEmpty()
        pool.tryReserve().isEmpty()

        cleanup:
        next?.close()
        original?.close()
    }
}
