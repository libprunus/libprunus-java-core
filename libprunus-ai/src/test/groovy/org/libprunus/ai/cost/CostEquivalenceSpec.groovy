package org.libprunus.ai.cost

import static org.libprunus.ai.cost.CostIssue.*
import static org.libprunus.ai.cost.Overlap.SEPARATE
import static org.libprunus.ai.cost.RateUnit.*
import static org.libprunus.ai.cost.WriteAccounting.ADDED_TO_ORDINARY
import static org.libprunus.ai.cost.fixture.CostFacts.*
import static org.libprunus.ai.usage.Dimension.*
import static org.libprunus.ai.usage.QuantitySource.*
import static org.libprunus.ai.usage.fixture.MeteringFacts.*

import org.libprunus.ai.usage.Quantity
import org.libprunus.ai.usage.UsageCheck
import org.libprunus.ai.usage.UsageIssue
import org.libprunus.ai.usage.UsageNormalizer
import org.libprunus.ai.usage.UsageNormalizer.InputPartition
import org.libprunus.ai.usage.UsageNormalizer.WriteContainer
import org.libprunus.ai.usage.WriteTierShape
import spock.lang.Specification

class CostEquivalenceSpec extends Specification {

    def "prices normalized call and homogeneous group through Cost.calculate"() {
        given:
        def basis = pinned(schedule(terms([rate(OUTPUT, 1.25), rate(ORDINARY_INPUT, 0.10, ONE, Set.of(DERIVED))])))
        def usage = UsageNormalizer.builder().inputPartition(InputPartition.TOTAL_INCLUDES_DISJOINT_CACHE)
                .writeContainer(WriteContainer.ABSENT).number(TOTAL_INPUT, '100').number(CACHE_READ, '40')
                .number(CACHE_WRITE, '10').number(OUTPUT, '7').build()
        def combined = group(2, [total(TOTAL_INPUT, 200, coverage(2)), total(CACHE_READ, 80, coverage(2)),
                                 total(CACHE_WRITE, 20, coverage(2)), total(OUTPUT, 14, coverage(2)),
                                 total(ORDINARY_INPUT, 100, coverage(0, 2), DERIVED)]).build()

        when:
        def individual = Cost.calculate(input(basis, new Metering.Call(usage)))
        def grouped = Cost.calculate(input(basis, new Metering.Group(combined, new ContextSelection.NoPricedBand())))

        then:
        individual.currency() == Optional.of(USD)
        individual.subtotal().orElseThrow() == 13.75
        individual.issues().empty
        grouped.currency() == individual.currency()
        grouped.subtotal().orElseThrow() == 27.50
        grouped.issues() == individual.issues()
    }

    def "retains each amount state and issue set from calls to homogeneous groups (#scenario)"() {
        given:
        def ordinaryRate = rate(ORDINARY_INPUT, coefficient, ONE, Set.of(PROVIDER_FIELD, VERIFIED_ZERO))
        def rates = [ordinaryRate] + independentRates
        def basis = version.basis(rates, currency)
        def counts = [:]
        def totals = []
        def applicability = []
        if (quantity instanceof Quantity.Reported) {
            counts[ORDINARY_INPUT] = quantity
            totals.add(total(ORDINARY_INPUT, quantity.value() * 2G, coverage(2), quantity.source()))
        } else if (quantity instanceof Quantity.NotApplicable) {
            counts[ORDINARY_INPUT] = quantity
            applicability.add(ORDINARY_INPUT)
        }
        if (!independentRates.isEmpty()) {
            counts[OUTPUT] = 2L
            totals.add(total(OUTPUT, 4, coverage(2)))
        }
        def usage = call(counts, [:], WriteTierShape.ABSENT, checks)
        def combined = group(2, totals, WriteTierShape.ABSENT, checks).notApplicable(Set.copyOf(applicability)).build()

        when:
        def individual = Cost.calculate(input(basis, usage, priceMatch, verified))
        def grouped = Cost.calculate(input(basis, new Metering.Group(combined, new ContextSelection.NoPricedBand()),
                priceMatch, verified))

        then:
        individual.currency().orElse(null) == currency
        individual.subtotal().orElse(null) == amount
        individual.issues() == issues
        grouped.currency() == individual.currency()
        grouped.subtotal().orElse(null) == groupedAmount
        grouped.issues() == individual.issues()

        where:
        scenario | quantity | coefficient | independentRates | currency | version | checks | priceMatch | verified || amount | groupedAmount | issues
        Scenario.PROVIDER_ZERO | new Quantity.Reported(0, PROVIDER_FIELD) | 1.25 | [] | USD | Version.PINNED | [] | match() | true || 0.00 | 0.00 | Set.of()
        Scenario.VERIFIED_ZERO | new Quantity.Reported(0, VERIFIED_ZERO) | 1.25 | [] | USD | Version.PINNED | [] | match() | true || 0.00 | 0.00 | Set.of()
        Scenario.NO_QUANTITY | new Quantity.Unreported() | 1.25 | [] | USD | Version.PINNED | [] | match() | true || null | null | Set.of(QUANTITY_MISSING)
        Scenario.PARTIAL | new Quantity.Unreported() | 1.25 | [rate(OUTPUT, 1.25)] | USD | Version.PINNED | [] | match() | true || 2.50 | 5.00 | Set.of(QUANTITY_MISSING)
        Scenario.NO_RATE | new Quantity.Reported(4, PROVIDER_FIELD) | null | [rate(OUTPUT, 1.25)] | USD | Version.PINNED | [] | match() | true || 2.50 | 5.00 | Set.of(RATE_MISSING)
        Scenario.JOINT_CONFLICT | new Quantity.Reported(4, PROVIDER_FIELD) | 1.25 | [rate(OUTPUT, 1.25)] | USD | Version.PINNED | [new UsageCheck(UsageIssue.USAGE_PARTITION_CONFLICT, Set.of(ORDINARY_INPUT))] | match() | true || 2.50 | 5.00 | Set.of(JOINT_QUANTITY_CONFLICT)
        Scenario.INAPPLICABLE | new Quantity.NotApplicable() | 1.25 | [] | USD | Version.PINNED | [] | match() | true || null | null | Set.of()
        Scenario.NO_PROFILE | new Quantity.Reported(4, PROVIDER_FIELD) | 1.25 | [] | USD | Version.PINNED | [] | match() | false || null | null | Set.of(PROFILE_UNVERIFIED)
        Scenario.NO_MATCH | new Quantity.Reported(4, PROVIDER_FIELD) | 1.25 | [] | USD | Version.PINNED | [] | match(region: 'region-b') | true || null | null | Set.of(RATE_MISSING)
        Scenario.NO_CURRENCY | new Quantity.Reported(4, PROVIDER_FIELD) | 1.25 | [] | null | Version.PINNED | [] | match() | true || null | null | Set.of(CURRENCY_MISSING)
        Scenario.NO_VERSION | new Quantity.Reported(4, PROVIDER_FIELD) | 1.25 | [] | null | Version.MISSING | [] | match() | true || null | null | Set.of(VERSION_MISSING)
    }

    def "keeps each pinned price version independent for the same price match"() {
        given:
        def priceMatch = match()
        def first = pinned(schedule(terms([rate(OUTPUT, 3.00)]), priceMatch), USD, 'price-a')
        def second = pinned(schedule(terms([rate(OUTPUT, 5.00)]), priceMatch), USD, 'price-b')
        def usage = call([(OUTPUT): 2L])
        def pricingOrder = [first, second, first]

        when:
        def results = pricingOrder.collect { Cost.calculate(input(it, usage, priceMatch)) }

        then:
        results*.subtotal()*.orElseThrow() == [6.00, 10.00, 6.00]
        results.every { it.currency() == Optional.of(USD) && it.issues().empty }
    }

    def "compiles thousand-unit 3.00 to 0.003 and applies the exact coefficient (#unit)"() {
        given:
        def basis = pinned(schedule(terms([rate(OUTPUT, 3.00, unit)])))

        when:
        def one = Cost.calculate(input(basis, call([(OUTPUT): 1L])))
        def hundred = Cost.calculate(input(basis, call([(OUTPUT): 100L])))

        then:
        unit.decimalPlaces() == decimalPlaces
        one.subtotal().orElseThrow() == coefficient
        hundred.subtotal().orElseThrow() == hundredUnits
        [one, hundred].every { it.currency() == Optional.of(USD) && it.issues().empty }

        where:
        unit     || decimalPlaces | coefficient | hundredUnits
        ONE      || 0             | 3.00        | 300.00
        THOUSAND || 3             | 0.003       | 0.30
        MILLION  || 6             | 0.000003    | 0.0003
    }

    def "charges default five-minute writes only when the write container is absent (#shape, #tiers)"() {
        given:
        def builder = UsageNormalizer.builder().inputPartition(InputPartition.UNVERIFIED)
                .writeContainer(shape).number(OUTPUT, '6')
        if (shape == WriteContainer.NOT_APPLICABLE) {
            builder.notApplicable(CACHE_WRITE).notApplicable(CACHE_WRITE_FIVE_MINUTES)
                    .notApplicable(CACHE_WRITE_ONE_HOUR)
        } else {
            builder.number(CACHE_WRITE, '248')
        }
        tiers.each { dimension, count -> builder.number(dimension, count) }
        def basis = pinned(schedule(terms([rate(CACHE_WRITE_FIVE_MINUTES, 0.02),
                                          rate(CACHE_WRITE_ONE_HOUR, 0.05), rate(OUTPUT, 1.00)])))

        when:
        def result = Cost.calculate(input(basis, new Metering.Call(builder.build())))

        then:
        result.currency() == Optional.of(USD)
        result.subtotal().orElseThrow() == amount
        result.issues() == issues

        where:
        shape                        | tiers                                                            || amount | issues
        WriteContainer.ABSENT        | [:]                                                              || 10.96  | Set.of()
        WriteContainer.OBJECT        | [:]                                                              || 6.00   | Set.of(QUANTITY_MISSING)
        WriteContainer.OBJECT        | [(CACHE_WRITE_FIVE_MINUTES): '148']                              || 8.96   | Set.of(QUANTITY_MISSING)
        WriteContainer.OBJECT        | [(CACHE_WRITE_FIVE_MINUTES): '148', (CACHE_WRITE_ONE_HOUR): '100']|| 13.96 | Set.of()
        WriteContainer.OBJECT        | [(CACHE_WRITE_FIVE_MINUTES): '147', (CACHE_WRITE_ONE_HOUR): '100']|| 6.00  | Set.of(JOINT_QUANTITY_CONFLICT)
        WriteContainer.NULL          | [:]                                                              || 6.00   | Set.of(QUANTITY_MISSING)
        WriteContainer.NON_OBJECT    | [:]                                                              || 6.00   | Set.of(QUANTITY_MISSING)
        WriteContainer.NOT_APPLICABLE| [:]                                                              || 6.00   | Set.of()
    }

    def "retains original cache-write coverage and derived totals through group pricing"() {
        given:
        def normalized = UsageNormalizer.builder().inputPartition(InputPartition.ORDINARY_EXCLUDES_DISJOINT_CACHE)
                .writeContainer(WriteContainer.OBJECT).number(ORDINARY_INPUT, '10').notApplicable(CACHE_READ)
                .number(CACHE_WRITE_FIVE_MINUTES, '148').number(CACHE_WRITE_ONE_HOUR, '100').build()
        def report = coverage(1)
        def write = total(CACHE_WRITE, 248, coverage(0, 1), DERIVED)
        def combined = group(1, [write, total(ORDINARY_INPUT, 10, report),
                                 total(CACHE_WRITE_FIVE_MINUTES, 148, report),
                                 total(CACHE_WRITE_ONE_HOUR, 100, report),
                                 total(TOTAL_INPUT, 258, coverage(0, 1), DERIVED)], WriteTierShape.COMPLETE)
                .notApplicable(Set.of(CACHE_READ)).build()
        def basis = pinned(schedule(terms([rate(CACHE_WRITE_FIVE_MINUTES, 0.02),
                rate(CACHE_WRITE_ONE_HOUR, 0.05), rate(ORDINARY_INPUT, 0.10)])))

        when:
        def individual = Cost.calculate(input(basis, new Metering.Call(normalized)))
        def grouped = Cost.calculate(input(basis, new Metering.Group(combined, new ContextSelection.NoPricedBand())))

        then:
        normalized.quantity(CACHE_WRITE) == new Quantity.Unreported()
        normalized.derivedQuantity(CACHE_WRITE) == Optional.of(new Quantity.Reported(248, DERIVED))
        normalized.derivedQuantity(TOTAL_INPUT) == Optional.of(new Quantity.Reported(258, DERIVED))
        combined.totals().findAll { it.dimension() == CACHE_WRITE } == [write]
        write.coverage().reported() == 0G
        write.coverage().missing().unreported() == 1G
        write.coverage().missing().notApplicable() == 0G
        individual.currency() == Optional.of(USD)
        individual.subtotal().orElseThrow() == 8.96
        individual.issues().empty
        grouped == individual
    }

    def "preserves valid aggregate quantities above the single-observation maximum"() {
        given:
        def amount = 18_446_744_073_709_551_614G
        def usage = group(2, [total(OUTPUT, amount, coverage(2))]).build()
        def basis = pinned(schedule(terms([rate(OUTPUT, 0.01)])))

        when:
        def result = Cost.calculate(input(basis, new Metering.Group(usage, new ContextSelection.NoPricedBand())))

        then:
        usage.totals().first().exactSum() == amount
        result.currency() == Optional.of(USD)
        result.subtotal().orElseThrow() == 184_467_440_737_095_516.14
        result.issues().empty
    }

    def "prices the search count by the pinned unit for every search-content overlap (#scenario, #overlap)"() {
        given:
        def basis = pinned(schedule(terms([rate(ORDINARY_INPUT, 0.22)], ADDED_TO_ORDINARY, SEPARATE, overlap,
                [searchRate(0.25, 'billable-request', 'conversion-a')])))
        def facts = [(ORDINARY_INPUT): 10L] + searchFacts

        when:
        def result = Cost.calculate(input(basis, call(facts), priceMatch))

        then:
        result.currency() == Optional.of(USD)
        result.subtotal().orElse(null) == amount
        result.issues() == issues

        where:
        scenario | overlap | searchFacts | priceMatch || amount | issues
        SearchScenario.VERIFIED | Overlap.INCLUDED | [(SEARCH): 3L] | match() || 2.95 | Set.of()
        SearchScenario.VERIFIED | SEPARATE | [(SEARCH): 3L] | match() || 2.95 | Set.of()
        SearchScenario.UNREPORTED | Overlap.INCLUDED | [:] | match() || 2.20 | Set.of(QUANTITY_MISSING)
        SearchScenario.UNREPORTED | SEPARATE | [:] | match() || 2.20 | Set.of(QUANTITY_MISSING)
        SearchScenario.UNMATCHED_RULE | Overlap.INCLUDED | [(SEARCH): 3L] | match(rule: 'billing-b') || null | Set.of(RATE_MISSING)
    }

    private enum Scenario {
        PROVIDER_ZERO, VERIFIED_ZERO, NO_QUANTITY, PARTIAL, NO_RATE, JOINT_CONFLICT,
        INAPPLICABLE, NO_PROFILE, NO_MATCH, NO_CURRENCY, NO_VERSION
    }

    private enum SearchScenario {
        VERIFIED, UNREPORTED, UNMATCHED_RULE
    }
    private enum Version {
        MISSING, PINNED

        PriceBasis basis(List<Rate> rates, Currency currency) {
            switch (this) {
                case MISSING: return new PriceBasis.Missing()
                case PINNED: return pinned(schedule(terms(rates)), currency)
            }
            throw new AssertionError(this)
        }
    }
}
