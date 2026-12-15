package org.libprunus.ai.cost

import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.cost.fixture.CostFacts.*
import static org.libprunus.ai.usage.Dimension.OUTPUT

import spock.lang.Specification

class CostInputSpec extends Specification {

    def "building a verified cost input permits exact pricing of its metering"() {
        given:
        def priceMatch = match()
        def pricing = pinned(schedule(terms([rate(OUTPUT, 2.00)]), priceMatch))
        def builder = CostInput.builder().pricing(pricing).match(priceMatch)
                .metering(call([(OUTPUT): 3L])).profileVerified(true)

        when:
        def original = builder.build()

        then:
        Cost.calculate(original) == expected(USD, 6.00)
    }

    def "refuses to publish a cost input twice from one builder"() {
        given:
        def priceMatch = match()
        def pricing = pinned(schedule(terms([rate(OUTPUT, 2.00)]), priceMatch))
        def builder = spentBuilder(CostInput.builder().pricing(pricing).match(priceMatch)
                .metering(call([(OUTPUT): 3L])).profileVerified(true))

        when:
        builder.build()

        then:
        def error = thrown(IllegalStateException)
        error.message == 'The builder has already been used'
    }
}
