package org.libprunus.ai.cost

import static org.libprunus.ai.cost.fixture.CostFacts.selection
import static org.libprunus.ai.usage.Dimension.OUTPUT

import spock.lang.Specification

class SearchChargeSpec extends Specification {

    def "requires the search dimension even for a charge without a rate"() {
        given:
        def unit = new SearchBillingUnit('billable-request')
        def conversion = new SearchConversionVersion('conversion-a')

        when:
        new SearchCharge(selection(OUTPUT), Optional.empty(), unit, conversion)

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'A search charge needs the search quantity'
    }
}
