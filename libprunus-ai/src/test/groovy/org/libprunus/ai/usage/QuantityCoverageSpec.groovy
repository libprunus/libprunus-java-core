package org.libprunus.ai.usage

import static org.libprunus.ai.usage.fixture.MeteringFacts.coverage

import spock.lang.Specification

class QuantityCoverageSpec extends Specification {

    def "retains exact counts for each original reporting state independently"() {
        given:
        def missing = coverage(0, 2, 3).missing()
        def reported = 9_223_372_036_854_775_808G

        when:
        def coverage = new QuantityCoverage(reported, missing)

        then:
        coverage.reported() == reported
        coverage.missing().unreported() == 2G
        coverage.missing().notApplicable() == 3G
    }

    def "refuses negative reported coverage"() {
        given:
        def missing = coverage(0).missing()

        when:
        new QuantityCoverage(-1G, missing)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Reported coverage must be nonnegative'
    }

    def "requires explicit missing coverage even for a fully reported quantity"() {
        given:
        MissingQuantities missing = null

        when:
        new QuantityCoverage(1G, missing)

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Missing coverage is required'
    }
}
