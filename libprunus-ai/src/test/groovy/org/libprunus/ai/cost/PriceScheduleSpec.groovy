package org.libprunus.ai.cost

import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.cost.Overlap.*
import static org.libprunus.ai.cost.WriteAccounting.*
import static org.libprunus.ai.cost.fixture.CostFacts.*
import static org.libprunus.ai.usage.Dimension.*

import spock.lang.Specification

class PriceScheduleSpec extends Specification {

    def "refuses duplicate charges across independent and band terms"() {
        given:
        def independent = terms([rate(OUTPUT, 1.00)])
        def bands = [(SMALL): terms([rate(OUTPUT, 2.00)]), (LARGE): terms([rate(ORDINARY_INPUT, 3.00)])]

        when:
        banded(independent, bands).build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Independent and band charges must be disjoint and self-contained'
    }

    def "refuses a replacement write charge split across independent and band terms"() {
        given:
        def independent = terms([rate(TOTAL_INPUT, 1.00)], REPLACES_ORDINARY, SEPARATE)
        def bands = [(SMALL): terms([rate(CACHE_WRITE, 2.00)], REPLACES_ORDINARY),
                     (LARGE): terms([rate(CACHE_WRITE, 3.00)], REPLACES_ORDINARY)]

        when:
        banded(independent, bands).build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Independent and band charges must be disjoint and self-contained'
    }

    def "refuses dependent charges split between independent and band terms (#firstDimension and #secondDimension)"() {
        given:
        def first = terms([rate(firstDimension, 1.00)], ADDED_TO_ORDINARY, firstOverlap)
        def second = terms([rate(secondDimension, 2.00)], secondWrites)

        when:
        banded(second, [(SMALL): first, (LARGE): first]).build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Independent and band charges must be disjoint and self-contained'

        where:
        firstDimension | secondDimension          | firstOverlap | secondWrites
        CACHE_WRITE    | CACHE_WRITE_FIVE_MINUTES | SEPARATE     | ADDED_TO_ORDINARY
        CACHE_WRITE    | CACHE_WRITE_ONE_HOUR     | SEPARATE     | ADDED_TO_ORDINARY
        TOTAL_INPUT    | ORDINARY_INPUT           | SEPARATE     | ADDED_TO_ORDINARY
        TOTAL_INPUT    | CACHE_WRITE_ONE_HOUR     | SEPARATE     | REPLACES_ORDINARY
        OUTPUT         | REASONING                | INCLUDED     | ADDED_TO_ORDINARY
    }

    def "registers disjoint band charges whose accounting is self-contained (#firstDimension and #secondDimension)"() {
        given:
        def first = terms([rate(firstDimension, 1.00)], ADDED_TO_ORDINARY, firstOverlap)
        def second = terms([rate(secondDimension, 2.00)])
        def bands = [(SMALL): second, (LARGE): second]

        when:
        def result = banded(first, bands).build()

        then:
        result.independent() == first
        result.bands() == bands

        where:
        firstDimension | secondDimension          | firstOverlap
        CACHE_WRITE    | OUTPUT                   | SEPARATE
        TOTAL_INPUT    | OUTPUT                   | SEPARATE
        TOTAL_INPUT    | CACHE_WRITE              | SEPARATE
        OUTPUT         | CACHE_READ               | INCLUDED
        OUTPUT         | REASONING                | SEPARATE
    }

    def "refuses context registrations without complete increasing band thresholds (#scenario)"() {
        given:
        def independent = terms([rate(OUTPUT, 1.00)])
        def bands = [(SMALL): terms([rate(ORDINARY_INPUT, 2.00)]),
                     (LARGE): terms([rate(ORDINARY_INPUT, 3.00)])]

        when:
        def thresholds = [new ContextThreshold(SMALL, lower), new ContextThreshold(upperBand, upper)]
        def context = new ContextRule(selection(TOTAL_INPUT), thresholds, fallback)
        PriceSchedule.builder().match(match()).independent(independent).context(context).bands(bands).build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        scenario          | lower | upper | upperBand                | fallback || message
        'equal bounds'    | 100G  | 100G  | LARGE                    | new MissingContextBand.Unpriced() || 'Context thresholds must be increasing and unique by band'
        'descending'      | 100G  | 99G   | LARGE                    | new MissingContextBand.Unpriced() || 'Context thresholds must be increasing and unique by band'
        'duplicate band'  | 100G  | 200G  | SMALL                    | new MissingContextBand.Unpriced() || 'Context thresholds must be increasing and unique by band'
        'undeclared band' | 100G  | 200G  | new ContextBand('other') | new MissingContextBand.Unpriced() || 'Every context band requires exactly one threshold and price'
        'bad fallback'    | 100G  | 200G  | LARGE                    | new MissingContextBand.Fixed(new ContextBand('other')) || 'Missing context fallback requires a registered band'
    }

    def "rejects band pricing unless accompanied by context thresholds (#context)"() {
        given:
        def builder = PriceSchedule.builder().match(match()).independent(terms([rate(OUTPUT, 2.00)]))
                .bands([(SMALL): terms([rate(ORDINARY_INPUT, 1.00)])])
        if (context != null) {
            builder.context(context)
        }

        when:
        builder.build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == message

        where:
        context                                                                      || message
        null                                                                         || 'Bands require a context rule'
        new ContextRule(selection(TOTAL_INPUT), [], new MissingContextBand.Unpriced()) || 'Every context band requires exactly one threshold and price'
    }

    def "building a price schedule retains its independent terms"() {
        given:
        def declared = terms([rate(OUTPUT, 2.00)])
        def builder = PriceSchedule.builder().match(match()).independent(declared)

        when:
        def original = builder.build()

        then:
        original.independent() == declared
    }

    def "refuses to publish a price schedule twice from one builder"() {
        given:
        def declared = terms([rate(OUTPUT, 2.00)])
        def builder = spentBuilder(PriceSchedule.builder().match(match()).independent(declared))

        when:
        builder.build()

        then:
        def error = thrown(IllegalStateException)
        error.message == 'The builder has already been used'
    }
}
