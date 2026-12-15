package org.libprunus.ai.schema

import spock.lang.Specification

class StrictnessSpec extends Specification {

    def "schema strictness values contain exactly RELAXED and STRICT in declaration order"() {
        given:
        def expected = [Strictness.RELAXED, Strictness.STRICT]

        when:
        def strictnessValues = Strictness.values().toList()

        then:
        !strictnessValues.isEmpty()
        strictnessValues.size() == expected.size()
        strictnessValues == expected
    }
}
