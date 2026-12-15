package org.libprunus.ai.usage

import static org.libprunus.ai.usage.Dimension.CACHE_WRITE
import static org.libprunus.ai.usage.Dimension.CACHE_WRITE_FIVE_MINUTES
import static org.libprunus.ai.usage.Dimension.CACHE_WRITE_ONE_HOUR
import static org.libprunus.ai.usage.QuantitySource.DERIVED
import static org.libprunus.ai.usage.QuantitySource.PROVIDER_FIELD
import static org.libprunus.ai.usage.fixture.MeteringFacts.coverage
import static org.libprunus.ai.usage.fixture.MeteringFacts.total

import spock.lang.Shared
import spock.lang.Specification

class WriteTiersSpec extends Specification {
    private static final String FIT_MESSAGE = 'A reported write tier must fit the applicable total'
    private static final String AGREE_MESSAGE = 'Complete write tiers must agree with the total'
    private static final long LONG_MAXIMUM = Long.MAX_VALUE
    private static final BigInteger BEYOND_LONG = 9_223_372_036_854_775_808G

    @Shared
    static final List<List> AGREEING = [
        ['no evidence', null, null, null, false],
        ['total only', null, null, 5, false],
        ['five-minute tier without a total', 2, null, null, false],
        ['five-minute tier below the total', 2, null, 5, false],
        ['five-minute tier equal to the total', 5, null, 5, false],
        ['one-hour tier below the total', null, 2, 5, false],
        ['both tiers summing to the total', 2, 3, 5, false],
        ['both tiers without a total', 2, 3, null, false],
        ['inapplicable total without tiers', null, null, null, true],
    ]

    @Shared
    static final List<List> DISAGREEING = [
        ['five-minute tier above the total', 6, null, 5, false, FIT_MESSAGE],
        ['one-hour tier above the total', null, 6, 5, false, FIT_MESSAGE],
        ['both tiers below the total', 2, 3, 6, false, AGREE_MESSAGE],
        ['both tiers above the total', 2, 3, 4, false, AGREE_MESSAGE],
        ['inapplicable total with a five-minute tier', 2, null, null, true, FIT_MESSAGE],
        ['inapplicable total with both tiers', 2, 3, null, true, AGREE_MESSAGE],
    ]

    def "an observation accepts #scenario"() {
        when:
        def compatible = WriteTiers.compatibleTotal(quantity(five), quantity(hour), totalQuantity(totalValue, inapplicable))

        then:
        compatible

        where:
        [scenario, five, hour, totalValue, inapplicable] << AGREEING
    }

    def "an observation refuses #scenario"() {
        when:
        def compatible = WriteTiers.compatibleTotal(quantity(five), quantity(hour), totalQuantity(totalValue, inapplicable))

        then:
        !compatible

        where:
        [scenario, five, hour, totalValue, inapplicable, message] << DISAGREEING
    }

    def "an observation whose tiers sum beyond long accepts an absent total and refuses any reported total"() {
        expect:
        WriteTiers.compatibleTotal(quantity(LONG_MAXIMUM), quantity(1), new Quantity.Unreported())
        !WriteTiers.compatibleTotal(quantity(LONG_MAXIMUM), quantity(1), quantity(LONG_MAXIMUM))
        !WriteTiers.compatibleTotal(quantity(LONG_MAXIMUM), quantity(1), quantity(0))
    }

    def "validating observation totals refuses a disagreeing complete total with the complete message"() {
        when:
        WriteTiers.validateTotal(quantity(2), quantity(3), quantity(6), WriteTierShape.COMPLETE)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == AGREE_MESSAGE
    }

    def "validating observation totals accepts an agreeing complete total"() {
        when:
        WriteTiers.validateTotal(quantity(2), quantity(3), quantity(5), WriteTierShape.COMPLETE)

        then:
        noExceptionThrown()
    }

    def "a group accepts #scenario"() {
        given:
        def original = groupTotals(five, hour, totalValue)

        when:
        WriteTiers.validateTotals(original, null, inapplicable)

        then:
        noExceptionThrown()

        where:
        [scenario, five, hour, totalValue, inapplicable] << AGREEING
    }

    def "a group refuses #scenario"() {
        given:
        def original = groupTotals(five, hour, totalValue)

        when:
        WriteTiers.validateTotals(original, null, inapplicable)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        [scenario, five, hour, totalValue, inapplicable, message] << DISAGREEING
    }

    def "a group accepts a tier sum beyond long that equals its total exactly (#totalValue)"() {
        given:
        def original = groupTotals(LONG_MAXIMUM, 1, totalValue)

        when:
        WriteTiers.validateTotals(original, null, false)

        then:
        noExceptionThrown()

        where:
        totalValue << [BEYOND_LONG, null]
    }

    def "a group refuses a tier sum beyond long when its total is the long maximum"() {
        given:
        def original = groupTotals(LONG_MAXIMUM, 1, LONG_MAXIMUM)

        when:
        WriteTiers.validateTotals(original, null, false)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == AGREE_MESSAGE
    }

    def "a group accepts a derived total equal to its tier sum"() {
        given:
        def original = groupTotals(2, 3, null)
        def derived = total(CACHE_WRITE, 5, coverage(0, 1), DERIVED)

        when:
        WriteTiers.validateTotals(original, derived, false)

        then:
        noExceptionThrown()
    }

    def "a group refuses a derived total that differs from its tier sum"() {
        given:
        def original = groupTotals(2, 3, null)
        def derived = total(CACHE_WRITE, 6, coverage(0, 1), DERIVED)

        when:
        WriteTiers.validateTotals(original, derived, false)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == AGREE_MESSAGE
    }

    private static Quantity quantity(Number value) {
        value == null ? new Quantity.Unreported() : new Quantity.Reported(value as long, PROVIDER_FIELD)
    }

    private static Quantity totalQuantity(Number value, boolean inapplicable) {
        inapplicable ? new Quantity.NotApplicable() : quantity(value)
    }

    private static Map<Dimension, MeteredTotal> groupTotals(Number five, Number hour, Number totalValue) {
        def totals = [:]
        [(CACHE_WRITE_FIVE_MINUTES): five, (CACHE_WRITE_ONE_HOUR): hour, (CACHE_WRITE): totalValue].each { dimension, amount ->
            if (amount != null) {
                totals[dimension] = total(dimension, amount, coverage(1))
            }
        }
        totals
    }
}
