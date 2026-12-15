package org.libprunus.ai.usage

import static org.libprunus.ai.usage.Dimension.*
import static org.libprunus.ai.usage.QuantitySource.*
import static org.libprunus.ai.usage.fixture.MeteringFacts.coverage

import spock.lang.Specification

class MeteredTotalSpec extends Specification {

    def "keeps a derived sum above the observation maximum with its original missing coverage"() {
        given:
        def originallyMissing = coverage(0, 2)
        def exactSum = 18_446_744_073_709_551_614G

        when:
        def total = new MeteredTotal(TOTAL_INPUT, exactSum, originallyMissing, DERIVED)

        then:
        total.dimension() == TOTAL_INPUT
        total.exactSum() == exactSum
        total.source() == DERIVED
        total.coverage().reported() == 0G
        total.coverage().missing().unreported() == 2G
    }

    def "refuses impossible sums for the stated source (#source, #amount)"() {
        given:
        def reported = coverage(2)

        when:
        new MeteredTotal(OUTPUT, amount, reported, source)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        amount | source || message
        -1G    | PROVIDER_FIELD || 'Metered sum must be nonnegative'
        1G     | VERIFIED_ZERO || 'Verified zero must have a zero sum'
    }
}
