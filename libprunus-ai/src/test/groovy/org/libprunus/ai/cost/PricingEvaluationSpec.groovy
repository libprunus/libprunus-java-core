package org.libprunus.ai.cost

import static org.libprunus.ai.cost.CostIssue.*
import static org.libprunus.ai.cost.WriteAccounting.REPLACES_ORDINARY
import static org.libprunus.ai.cost.fixture.CostFacts.*
import static org.libprunus.ai.usage.Dimension.*
import static org.libprunus.ai.usage.UsageIssue.USAGE_PARTITION_CONFLICT
import static org.libprunus.ai.usage.fixture.MeteringFacts.*

import org.libprunus.ai.usage.Dimension
import org.libprunus.ai.usage.Quantity
import org.libprunus.ai.usage.UsageCheck
import org.libprunus.ai.usage.UsageNormalizer
import org.libprunus.ai.usage.UsageNormalizer.InputPartition
import org.libprunus.ai.usage.UsageNormalizer.WriteContainer
import org.libprunus.ai.usage.WriteTierShape
import spock.lang.Specification

class PricingEvaluationSpec extends Specification {

    def "suppresses context pricing when the context quantity is conflicting"() {
        given:
        def basis = pinned(banded(terms([rate(OUTPUT, 2.00)]),
                [(SMALL): terms([rate(ORDINARY_INPUT, 1.00)]), (LARGE): terms([rate(ORDINARY_INPUT, 3.00)])]).build())
        def usage = call([(TOTAL_INPUT): 100L, (ORDINARY_INPUT): 10L, (OUTPUT): 6L], [:], WriteTierShape.ABSENT,
                [new UsageCheck(USAGE_PARTITION_CONFLICT, Set.of(TOTAL_INPUT))])

        when:
        def result = Cost.calculate(input(basis, usage))

        then:
        result == expected(USD, 12.00, Set.of(JOINT_QUANTITY_CONFLICT))
    }

    def "distinguishes missing context from a count above the last band in calls and groups (#contextCount)"() {
        given:
        def basis = pinned(banded(terms([rate(OUTPUT, 2.00)]),
                [(SMALL): terms([rate(ORDINARY_INPUT, 1.00)]), (LARGE): terms([rate(ORDINARY_INPUT, 3.00)])]).build())
        def counts = [(ORDINARY_INPUT): 5L, (OUTPUT): 3L]
        def totals = [total(ORDINARY_INPUT, 10, coverage(2)), total(OUTPUT, 6, coverage(2))]
        if (contextCount != null) {
            counts[TOTAL_INPUT] = contextCount
            totals.add(total(TOTAL_INPUT, contextCount * 2G, coverage(2)))
        }
        def usage = group(2, totals).build()

        when:
        def individual = Cost.calculate(input(basis, call(counts)))
        def grouped = Cost.calculate(input(basis, new Metering.Group(usage, new ContextSelection.NoPricedBand())))

        then:
        individual == expected(USD, 6.00, Set.of(issue))
        grouped == expected(USD, 12.00, Set.of(issue))

        where:
        contextCount || issue
        null         || QUANTITY_MISSING
        201L         || RATE_MISSING
    }

    def "uses the reported context tier only when the write container is usable (#container)"() {
        given:
        def band = terms([rate(ORDINARY_INPUT, 3.00)])
        def context = new ContextRule(selection(CACHE_WRITE_ONE_HOUR),
                [new ContextThreshold(SMALL, 100G)], new MissingContextBand.Unpriced())
        def schedule = PriceSchedule.builder().match(match()).context(context)
                .independent(terms([rate(OUTPUT, 2.00)])).bands([(SMALL): band]).build()
        def usage = UsageNormalizer.builder().inputPartition(InputPartition.UNVERIFIED)
                .writeContainer(container).number(CACHE_WRITE_ONE_HOUR, '5')
                .number(ORDINARY_INPUT, '10').number(OUTPUT, '6').build()

        when:
        def result = Cost.calculate(input(pinned(schedule), new Metering.Call(usage)))

        then:
        result == expected(USD, amount, issues)

        where:
        container             || amount | issues
        WriteContainer.OBJECT || 42.00  | Set.of()
        WriteContainer.NULL   || 12.00  | Set.of(QUANTITY_MISSING)
    }

    def "retains the independent and known write charges when replacement accounting has #scenario"() {
        given:
        def basis = pinned(schedule(terms([rate(OUTPUT, 2.00), rate(TOTAL_INPUT, 1.00),
                                          rate(CACHE_WRITE, 3.00)], REPLACES_ORDINARY)))
        def counts = [(OUTPUT): 6L] + observed

        when:
        def result = Cost.calculate(input(basis, call(counts, [:], WriteTierShape.ABSENT, checks)))

        then:
        result == expected(USD, amount, issues)

        where:
        scenario               | observed                                                        | checks                         || amount | issues
        'a conflicting write'  | [(TOTAL_INPUT): 10L, (CACHE_WRITE): 5L]                          | [conflict(CACHE_WRITE)]        || 12.00  | Set.of(JOINT_QUANTITY_CONFLICT)
        'a missing write'      | [(TOTAL_INPUT): 10L]                                           | []                             || 12.00  | Set.of(QUANTITY_MISSING)
        'a conflicting base'   | [(TOTAL_INPUT): 10L, (CACHE_WRITE): 5L]                          | [conflict(TOTAL_INPUT)]        || 27.00  | Set.of(JOINT_QUANTITY_CONFLICT)
        'an inapplicable base' | [(TOTAL_INPUT): new Quantity.NotApplicable(), (CACHE_WRITE): 5L]| []                             || 27.00  | Set.of()
        'more writes than input' | [(TOTAL_INPUT): 4L, (CACHE_WRITE): 5L]                        | []                             || 27.00  | Set.of(JOINT_QUANTITY_CONFLICT)
    }

    def "preserves a replacement write conflict when the next tier lacks a report"() {
        given:
        def basis = pinned(schedule(terms([rate(OUTPUT, 2.00), rate(TOTAL_INPUT, 1.00),
                                          rate(CACHE_WRITE_FIVE_MINUTES, 3.00), rate(CACHE_WRITE_ONE_HOUR, 0.00)],
                REPLACES_ORDINARY)))
        def usage = call([(OUTPUT): 6L, (TOTAL_INPUT): 10L, (CACHE_WRITE_FIVE_MINUTES): 5L], [:],
                WriteTierShape.PARTIAL, [conflict(CACHE_WRITE_FIVE_MINUTES)])

        when:
        def result = Cost.calculate(input(basis, usage))

        then:
        result == expected(USD, 12.00, Set.of(JOINT_QUANTITY_CONFLICT))
    }

    def "requires a replacement base with a zero rate only when there are writes to subtract (#writes)"() {
        given:
        def basis = pinned(schedule(terms([rate(OUTPUT, 2.00), rate(TOTAL_INPUT, 0.00),
                                          rate(CACHE_WRITE, 3.00)], REPLACES_ORDINARY)))
        def usage = call([(OUTPUT): 6L, (CACHE_WRITE): writes])

        when:
        def result = Cost.calculate(input(basis, usage))

        then:
        result == expected(USD, amount, issues)

        where:
        writes || amount | issues
        0L     || 12.00  | Set.of()
        5L     || 27.00  | Set.of(QUANTITY_MISSING)
    }

    private static UsageCheck conflict(Dimension dimension) {
        new UsageCheck(USAGE_PARTITION_CONFLICT, Set.of(dimension))
    }
}
