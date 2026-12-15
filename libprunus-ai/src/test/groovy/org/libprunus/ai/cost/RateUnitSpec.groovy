package org.libprunus.ai.cost

import spock.lang.Specification

class RateUnitSpec extends Specification {

    def "returns the exact decimal exponent for each supported pricing unit (#unit)"() {
        given:
        def supportedUnit = unit

        when:
        def decimalPlaces = supportedUnit.decimalPlaces()

        then:
        decimalPlaces == places

        where:
        unit              || places
        RateUnit.ONE      || 0
        RateUnit.THOUSAND || 3
        RateUnit.MILLION  || 6
    }
}
