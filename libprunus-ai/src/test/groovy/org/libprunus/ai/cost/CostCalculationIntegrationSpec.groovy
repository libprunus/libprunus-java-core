package org.libprunus.ai.cost

import static org.libprunus.ai.cost.CostIssue.JOINT_QUANTITY_CONFLICT
import static org.libprunus.ai.cost.CostIssue.QUANTITY_MISSING
import static org.libprunus.ai.cost.fixture.CostFacts.*
import static org.libprunus.ai.usage.Dimension.*
import static org.libprunus.ai.usage.QuantitySource.DERIVED
import static org.libprunus.ai.usage.QuantitySource.PROVIDER_FIELD
import static org.libprunus.ai.usage.UsageIssue.DERIVED_COUNT_OUT_OF_RANGE
import static org.libprunus.ai.usage.UsageIssue.USAGE_PARTITION_CONFLICT
import static org.libprunus.ai.usage.UsageIssue.WRITE_CONTAINER_INVALID
import static org.libprunus.ai.usage.fixture.MeteringFacts.coverage
import static org.libprunus.ai.usage.fixture.MeteringFacts.group
import static org.libprunus.ai.usage.fixture.MeteringFacts.total

import org.libprunus.ai.usage.UsageCheck
import org.libprunus.ai.usage.WriteTierShape
import spock.lang.Specification

class CostCalculationIntegrationSpec extends Specification {
    private static final BigDecimal OUTPUT_COST = 12.00
    private static final BigDecimal TOTAL_WRITE_COST = 15.00

    def "prices a total-only write directly"() {
        given:
        def basis = pinned(schedule(terms([rate(CACHE_WRITE, 3.00), rate(OUTPUT, 2.00)])))
        def usage = call([(OUTPUT): 6L, (CACHE_WRITE): 5L])

        when:
        def result = Cost.calculate(input(basis, usage))

        then:
        result == expected(USD, OUTPUT_COST + TOTAL_WRITE_COST)
    }

    def "withholds the direct total-write fee when only the #tier tier is reported alongside a total"() {
        given:
        def basis = pinned(schedule(terms([rate(CACHE_WRITE, 3.00), rate(OUTPUT, 2.00)])))
        def usage = call([(OUTPUT): 6L, (tier): 2L, (CACHE_WRITE): 5L], [:], WriteTierShape.PARTIAL)

        when:
        def result = Cost.calculate(input(basis, usage))

        then:
        result == expected(USD, OUTPUT_COST, Set.of(QUANTITY_MISSING))

        where:
        tier << [CACHE_WRITE_FIVE_MINUTES, CACHE_WRITE_ONE_HOUR]
    }

    def "withholds the direct total-write fee when a single tier is reported without a total"() {
        given:
        def basis = pinned(schedule(terms([rate(CACHE_WRITE, 3.00), rate(OUTPUT, 2.00)])))
        def usage = call([(OUTPUT): 6L, (CACHE_WRITE_ONE_HOUR): 2L], [:], WriteTierShape.PARTIAL)

        when:
        def result = Cost.calculate(input(basis, usage))

        then:
        result == expected(USD, OUTPUT_COST, Set.of(QUANTITY_MISSING))
    }

    def "withholds the direct total-write fee when the write container is malformed"() {
        given:
        def basis = pinned(schedule(terms([rate(CACHE_WRITE, 3.00), rate(OUTPUT, 2.00)])))
        def usage = call([(OUTPUT): 6L, (CACHE_WRITE): 5L], [:], WriteTierShape.INVALID_CONTAINER,
                [new UsageCheck(WRITE_CONTAINER_INVALID, Set.of(CACHE_WRITE_FIVE_MINUTES, CACHE_WRITE_ONE_HOUR))])

        when:
        def result = Cost.calculate(input(basis, usage))

        then:
        result == expected(USD, OUTPUT_COST, Set.of(QUANTITY_MISSING))
    }

    def "prices the direct total-write fee when both tiers agree with the total"() {
        given:
        def basis = pinned(schedule(terms([rate(CACHE_WRITE, 3.00), rate(OUTPUT, 2.00)])))
        def usage = call([(OUTPUT): 6L, (CACHE_WRITE_FIVE_MINUTES): 2L, (CACHE_WRITE_ONE_HOUR): 3L, (CACHE_WRITE): 5L],
                [:], WriteTierShape.COMPLETE)

        when:
        def result = Cost.calculate(input(basis, usage))

        then:
        result == expected(USD, OUTPUT_COST + TOTAL_WRITE_COST)
    }

    def "prices each tier of a complete breakdown at its own rate"() {
        given:
        def basis = pinned(schedule(terms([rate(CACHE_WRITE_FIVE_MINUTES, 3.00), rate(CACHE_WRITE_ONE_HOUR, 1.00),
                                          rate(OUTPUT, 2.00)])))
        def usage = call([(OUTPUT): 6L, (CACHE_WRITE_FIVE_MINUTES): 2L, (CACHE_WRITE_ONE_HOUR): 3L],
                [(CACHE_WRITE): 5L], WriteTierShape.COMPLETE)

        when:
        def result = Cost.calculate(input(basis, usage))

        then:
        result == expected(USD, OUTPUT_COST + 6.00 + 3.00)
    }

    def "blocks the direct total-write fee when the total conflicts with the tiers"() {
        given:
        def basis = pinned(schedule(terms([rate(CACHE_WRITE, 3.00), rate(OUTPUT, 2.00)])))
        def usage = call([(OUTPUT): 6L, (CACHE_WRITE_FIVE_MINUTES): 2L, (CACHE_WRITE_ONE_HOUR): 3L, (CACHE_WRITE): 9L],
                [:], WriteTierShape.CONFLICT, [new UsageCheck(USAGE_PARTITION_CONFLICT, Set.of(CACHE_WRITE))])

        when:
        def result = Cost.calculate(input(basis, usage))

        then:
        result == expected(USD, OUTPUT_COST, Set.of(JOINT_QUANTITY_CONFLICT))
    }

    def "reports a missing total-write quantity when the tier sum overflows the observation range"() {
        given:
        def basis = pinned(schedule(terms([rate(CACHE_WRITE, 3.00, RateUnit.ONE, Set.of(PROVIDER_FIELD, DERIVED)),
                                          rate(OUTPUT, 2.00)])))
        def usage = call([(OUTPUT): 6L, (CACHE_WRITE_FIVE_MINUTES): Long.MAX_VALUE, (CACHE_WRITE_ONE_HOUR): 1L],
                [:], WriteTierShape.COMPLETE, [new UsageCheck(DERIVED_COUNT_OUT_OF_RANGE, Set.of(CACHE_WRITE))])

        when:
        def result = Cost.calculate(input(basis, usage))

        then:
        result == expected(USD, OUTPUT_COST, Set.of(QUANTITY_MISSING))
    }

    def "prices a group's total-only write directly"() {
        given:
        def basis = pinned(schedule(terms([rate(CACHE_WRITE, 3.00), rate(OUTPUT, 2.00)])))
        def grouped = group(1, [total(OUTPUT, 6, coverage(1)), total(CACHE_WRITE, 5, coverage(1))]).build()

        when:
        def result = Cost.calculate(input(basis, new Metering.Group(grouped, new ContextSelection.NoPricedBand())))

        then:
        result == expected(USD, OUTPUT_COST + TOTAL_WRITE_COST)
    }

    def "withholds a group's direct total-write fee when only one tier is reported alongside a total"() {
        given:
        def basis = pinned(schedule(terms([rate(CACHE_WRITE, 3.00), rate(OUTPUT, 2.00)])))
        def grouped = group(1, [total(OUTPUT, 6, coverage(1)), total(CACHE_WRITE_FIVE_MINUTES, 2, coverage(1)),
                                total(CACHE_WRITE, 5, coverage(1))], WriteTierShape.PARTIAL).build()

        when:
        def result = Cost.calculate(input(basis, new Metering.Group(grouped, new ContextSelection.NoPricedBand())))

        then:
        result == expected(USD, OUTPUT_COST, Set.of(QUANTITY_MISSING))
    }
}
