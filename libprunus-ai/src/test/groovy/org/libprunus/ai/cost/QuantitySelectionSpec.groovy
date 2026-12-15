package org.libprunus.ai.cost

import static org.libprunus.ai.usage.Dimension.OUTPUT

import spock.lang.Specification

class QuantitySelectionSpec extends Specification {

    def "requires at least one eligible quantity source"() {
        given:

        when:
        new QuantitySelection(OUTPUT, Set.of())

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'At least one quantity source is required'
    }
}
