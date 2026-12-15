package org.libprunus.ai.cost

import static org.libprunus.ai.cost.Overlap.SEPARATE
import static org.libprunus.ai.cost.RateUnit.MILLION
import static org.libprunus.ai.cost.RateUnit.ONE
import static org.libprunus.ai.cost.WriteAccounting.ADDED_TO_ORDINARY
import static org.libprunus.ai.cost.fixture.CostFacts.call
import static org.libprunus.ai.cost.fixture.CostFacts.input
import static org.libprunus.ai.cost.fixture.CostFacts.pinned
import static org.libprunus.ai.cost.fixture.CostFacts.rate
import static org.libprunus.ai.cost.fixture.CostFacts.schedule
import static org.libprunus.ai.cost.fixture.CostFacts.selection
import static org.libprunus.ai.usage.Dimension.OUTPUT
import static org.libprunus.ai.usage.Dimension.SEARCH
import static org.libprunus.ai.usage.Dimension.SEARCH_BLOCKS
import static org.libprunus.ai.usage.Dimension.SEARCH_CONTENT_TOKENS

import spock.lang.Specification

class SearchContentChargeSpec extends Specification {

    private static PricingTerms.Builder terms(Overlap searchContent = SEPARATE) {
        PricingTerms.builder().rates([rate(OUTPUT, 1G)]).writes(ADDED_TO_ORDINARY).reasoning(SEPARATE)
                .searchContent(searchContent)
    }

    def "prices separately reported content as its own component beside the other charges"() {
        given:
        def pricing = pinned(schedule(terms().contentCharge(charge).build()))

        when:
        def result = Cost.calculate(input(pricing, call(usage)))

        then:
        verifyAll {
            result.issues().isEmpty()
            result.subtotal().get().compareTo(subtotal) == 0
            result.components().size() == componentCount
            result.components().any { it.dimension() == dimension }
        }

        where:
        charge                                                                       | usage                                                  || subtotal | componentCount | dimension
        new SearchContentCharge.Fixed(selection(SEARCH_BLOCKS), Optional.of(new UnitRate(0.5G, ONE))) | [(OUTPUT): 10, (SEARCH_BLOCKS): 4] || 12G | 2 | SEARCH_BLOCKS
        new SearchContentCharge.Fixed(selection(SEARCH), Optional.of(new UnitRate(0.5G, ONE)))        | [(OUTPUT): 10, (SEARCH): 3]        || 11.5G | 2 | SEARCH
        new SearchContentCharge.Metered(selection(SEARCH_CONTENT_TOKENS), Optional.of(new UnitRate(2G, MILLION))) | [(OUTPUT): 10, (SEARCH_CONTENT_TOKENS): 500000] || 11G | 2 | SEARCH_CONTENT_TOKENS
        new SearchContentCharge.Free()                                               | [(OUTPUT): 10]                                         || 10G | 1 | OUTPUT
    }

    def "reports a missing quantity for a declared content charge without inventing an amount"() {
        given:
        def pricing = pinned(schedule(terms().contentCharge(
                new SearchContentCharge.Metered(selection(SEARCH_CONTENT_TOKENS), Optional.of(new UnitRate(2G, MILLION)))).build()))

        when:
        def result = Cost.calculate(input(pricing, call([(OUTPUT): 10])))

        then:
        verifyAll {
            result.issues() == Set.of(CostIssue.QUANTITY_MISSING)
            result.components().find { it.dimension() == SEARCH_CONTENT_TOKENS }.amount().isEmpty()
        }
    }

    def "reports a missing rate for a declared content charge without a price"() {
        given:
        def pricing = pinned(schedule(terms().contentCharge(
                new SearchContentCharge.Fixed(selection(SEARCH_BLOCKS), Optional.empty())).build()))

        when:
        def result = Cost.calculate(input(pricing, call([(OUTPUT): 10, (SEARCH_BLOCKS): 4])))

        then:
        verifyAll {
            result.issues() == Set.of(CostIssue.RATE_MISSING)
            result.components().find { it.dimension() == SEARCH_BLOCKS }.amount().isEmpty()
        }
    }

    def "refuses a block charge over a dimension that does not count blocks"() {
        when:
        new SearchContentCharge.Fixed(selection(OUTPUT), Optional.empty())

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'A block charge needs the search or search block quantity'
    }

    def "refuses a token charge over a dimension that does not count content tokens"() {
        when:
        new SearchContentCharge.Metered(selection(SEARCH_BLOCKS), Optional.empty())

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'A token charge needs the search content token quantity'
    }
}
