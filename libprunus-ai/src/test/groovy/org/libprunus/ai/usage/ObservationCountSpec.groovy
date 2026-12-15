package org.libprunus.ai.usage

import spock.lang.Specification

class ObservationCountSpec extends Specification {

    def "keeps an observation count above the single-observation quantity bound exact"() {
        given:
        def amount = 9_223_372_036_854_775_808G

        when:
        def observations = new ObservationCount(amount)

        then:
        observations.value() == amount
    }

    def "refuses a negative number of observations"() {
        given:

        when:
        new ObservationCount(-1G)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Observation count must be nonnegative'
    }
}
