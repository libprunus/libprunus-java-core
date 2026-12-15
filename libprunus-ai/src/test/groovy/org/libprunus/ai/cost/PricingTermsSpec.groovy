package org.libprunus.ai.cost

import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.cost.Overlap.SEPARATE
import static org.libprunus.ai.cost.RateMode.INCLUDED
import static org.libprunus.ai.cost.RateUnit.ONE
import static org.libprunus.ai.cost.WriteAccounting.ADDED_TO_ORDINARY
import static org.libprunus.ai.cost.fixture.CostFacts.*
import static org.libprunus.ai.usage.Dimension.*

import org.libprunus.ai.usage.Dimension
import spock.lang.Specification

class PricingTermsSpec extends Specification {

    def "keeps a declared missing coefficient distinct from an included or zero rate"() {
        given:
        def unpriced = rate(OUTPUT, null)
        def zero = rate(CACHE_READ, 0.00)
        def included = new Rate(selection(REASONING), Optional.empty(), INCLUDED)

        when:
        def registered = terms([unpriced, zero, included], ADDED_TO_ORDINARY, Overlap.INCLUDED)

        then:
        registered.rates().size() == 3
        registered.rates().containsAll([unpriced, zero, included])
        registered.search().empty
    }

    def "charges a declared search rate for every search-content overlap (#overlap)"() {
        given:
        def ordinaryInput = rate(ORDINARY_INPUT, 0.22)
        def search = searchRate(0.25)

        when:
        def registered = terms([ordinaryInput], ADDED_TO_ORDINARY, SEPARATE, overlap, [search])

        then:
        registered.searchContent() == overlap
        registered.search() == [search]
        registered.chargeDimensions() == chargeDimensions

        where:
        overlap          || chargeDimensions
        Overlap.INCLUDED || Set.of(ORDINARY_INPUT, SEARCH)
        SEPARATE         || Set.of(ORDINARY_INPUT, SEARCH)
    }

    def "refuses duplicate charges within one set of terms (#kind)"() {
        given:
        when:
        terms(rates, ADDED_TO_ORDINARY, SEPARATE, SEPARATE, searches)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        kind       | rates                                     | searches                              || message
        'ordinary' | [rate(OUTPUT, 1.00), rate(OUTPUT, 2.00)]    | []                                    || 'Duplicate rate dimension'
        'search'   | [rate(OUTPUT, 1.00)]                        | [searchRate(0.25), searchRate(0.50)] || 'Duplicate search charge'
    }

    def "refuses a priced rate declared as included"() {
        given:

        when:
        new Rate(selection(REASONING), Optional.of(new UnitRate(0.10, ONE)), INCLUDED)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'An included rate cannot declare a price'
    }

    def "rejects overlapping independent charges within a set of terms (#dimensions)"() {
        given:
        def rates = dimensions.collect { rate(it, 1.00) }

        when:
        terms(rates, ADDED_TO_ORDINARY, reasoning)

        then:
        def error = thrown(IllegalArgumentException)
        error.message == message

        where:
        dimensions                            | reasoning        || message
        [REASONING]                           | Overlap.INCLUDED || 'Included reasoning cannot have an independent charge'
        [CACHE_WRITE, CACHE_WRITE_ONE_HOUR]     | SEPARATE         || 'Total writes and write tiers cannot both be charged'
        [TOTAL_INPUT, ORDINARY_INPUT]         | SEPARATE         || 'Total and ordinary input cannot both be charged'
    }

    def "builds terms with a single valid output rate"() {
        given:
        def original = rate(OUTPUT, 2.00)
        def builder = PricingTerms.builder().rates([original])
                .writes(ADDED_TO_ORDINARY).reasoning(SEPARATE).searchContent(SEPARATE)

        when:
        def registered = builder.build()

        then:
        registered.rates() == [original]
    }

    def "accepts one rate for each of the eight ordinary rate dimensions"() {
        given:
        def dimensions = [TOTAL_INPUT, CACHE_READ, CACHE_WRITE, OUTPUT, REASONING,
            CACHE_WRITE_FIVE_MINUTES, CACHE_WRITE_ONE_HOUR, ORDINARY_INPUT]
        def rates = dimensions.collect { new Rate(selection(it), Optional.empty(), RateMode.INCLUDED) }

        when:
        def pricing = terms(rates)

        then:
        pricing.rates() == rates
    }

    def "rejects an oversized ordinary-rate list without replacing the accepted rates"() {
        given:
        def original = rate(OUTPUT, 2.00)
        def builder = PricingTerms.builder().rates([original])
                .writes(ADDED_TO_ORDINARY).reasoning(SEPARATE).searchContent(SEPARATE)

        when:
        builder.rates(Collections.nCopies(Dimension.values().length, original))

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Too many ordinary rate declarations'

        builder.@rates == [original]
    }

    def "building pricing terms retains the supplied rate"() {
        given:
        def output = rate(OUTPUT, 2.00)
        def builder = PricingTerms.builder().rates([output])
                .writes(ADDED_TO_ORDINARY).reasoning(SEPARATE).searchContent(SEPARATE)

        when:
        def original = builder.build()

        then:
        original.rates() == [output]
    }

    def "refuses to publish pricing terms twice from one builder"() {
        given:
        def output = rate(OUTPUT, 2.00)
        def builder = spentBuilder(PricingTerms.builder().rates([output])
                .writes(ADDED_TO_ORDINARY).reasoning(SEPARATE).searchContent(SEPARATE))

        when:
        builder.build()

        then:
        def error = thrown(IllegalStateException)
        error.message == 'The builder has already been used'
    }

}
