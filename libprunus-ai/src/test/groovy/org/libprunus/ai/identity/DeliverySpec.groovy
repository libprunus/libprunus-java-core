package org.libprunus.ai.identity

import spock.lang.Specification

class DeliverySpec extends Specification {

    def "delivery values contain exactly SINGLE, STREAM, and BATCH in declaration order"() {
        given:
        def expected = [Delivery.SINGLE, Delivery.STREAM, Delivery.BATCH]

        when:
        def deliveries = Delivery.values().toList()

        then:
        !deliveries.isEmpty()
        deliveries.size() == expected.size()
        deliveries == expected
    }
}
