package org.libprunus.ai.usage

import static org.libprunus.ai.usage.QuantitySource.*

import spock.lang.Specification

class QuantitySpec extends Specification {

    def "refuses an invalid reported count at construction (#value, #source)"() {
        given:

        when:
        new Quantity.Reported(value, source)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid count for quantity source'

        where:
        value | source
        -1L   | PROVIDER_FIELD
        -1L   | DERIVED
        1L    | VERIFIED_ZERO
    }
}
