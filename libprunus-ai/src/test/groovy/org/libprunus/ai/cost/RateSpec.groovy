package org.libprunus.ai.cost

import static org.libprunus.ai.cost.fixture.CostFacts.rate
import static org.libprunus.ai.usage.Dimension.*

import spock.lang.Specification

class RateSpec extends Specification {

    def "rejects invalid ordinary rate declarations (#dimension, #amount)"() {
        given:

        when:
        rate(dimension, amount)

        then:
        def error = thrown(IllegalArgumentException)
        error.message == message

        where:
        dimension | amount || message
        SEARCH    | 1.00   || 'A rate requires an ordinary rate dimension'
        OUTPUT    | -1.00  || 'Rate amount must be nonnegative'
    }

    def "requires a unit for an explicit rate amount"() {
        given:
        RateUnit unit = null

        when:
        new UnitRate(1.00, unit)

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Rate unit is required'
    }
}
