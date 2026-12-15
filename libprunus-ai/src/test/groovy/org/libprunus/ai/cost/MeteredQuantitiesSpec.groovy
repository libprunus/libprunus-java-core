package org.libprunus.ai.cost

import static org.libprunus.ai.cost.CostIssue.*
import static org.libprunus.ai.cost.RateUnit.ONE
import static org.libprunus.ai.cost.fixture.CostFacts.*
import static org.libprunus.ai.usage.Dimension.*
import static org.libprunus.ai.usage.QuantitySource.*
import static org.libprunus.ai.usage.UsageIssue.USAGE_PARTITION_CONFLICT
import static org.libprunus.ai.usage.fixture.MeteringFacts.*

import org.libprunus.ai.usage.UsageCheck
import org.libprunus.ai.usage.WriteTierShape
import spock.lang.Specification

class MeteredQuantitiesSpec extends Specification {

    def "blocks the five-minute charge affected by the write conflict (#shape)"() {
        given:
        def basis = pinned(schedule(terms([rate(CACHE_WRITE_FIVE_MINUTES, 3.00), rate(OUTPUT, 2.00)])))
        def usage = call(counts + [(OUTPUT): 6L], [:], shape,
                [new UsageCheck(USAGE_PARTITION_CONFLICT, Set.of(affected))])

        when:
        def result = Cost.calculate(input(basis, usage))

        then:
        result == expected(USD, 12.00, Set.of(JOINT_QUANTITY_CONFLICT))

        where:
        shape                   | counts                           | affected
        WriteTierShape.ABSENT   | [(CACHE_WRITE): 5L]               | CACHE_WRITE
        WriteTierShape.CONFLICT | [(CACHE_WRITE_FIVE_MINUTES): 5L] | CACHE_WRITE_ONE_HOUR
    }

    def "uses only originally reported writes for the default five-minute charge in calls and groups (#source)"() {
        given:
        def basis = pinned(schedule(terms([rate(CACHE_WRITE_FIVE_MINUTES, 3.00, ONE, Set.of(PROVIDER_FIELD, DERIVED)),
                                          rate(OUTPUT, 2.00)])))
        def counts = [(OUTPUT): 6L] + original
        def grouped = group(1, [total(OUTPUT, 6, coverage(1)), total(CACHE_WRITE, 5, reporting, source)]).build()

        when:
        def callResult = Cost.calculate(input(basis, call(counts, derived)))
        def groupResult = Cost.calculate(input(basis, new Metering.Group(grouped, new ContextSelection.NoPricedBand())))

        then:
        callResult == expected(USD, amount, issues)
        groupResult == expected(USD, amount, issues)

        where:
        source         | original             | derived              | reporting      || amount | issues
        PROVIDER_FIELD | [(CACHE_WRITE): 5L]   | [:]                  | coverage(1)    || 27.00  | Set.of()
        DERIVED        | [:]                  | [(CACHE_WRITE): 5L]   | coverage(0, 1) || 12.00  | Set.of(QUANTITY_MISSING)
    }

    def "reports a missing charge quantity when its only observation comes from a disallowed source"() {
        given:
        def basis = pinned(schedule(terms([rate(ORDINARY_INPUT, 3.00, ONE, Set.of(DERIVED)), rate(OUTPUT, 2.00)])))
        def usage = call([(ORDINARY_INPUT): 5L, (OUTPUT): 6L])

        when:
        def result = Cost.calculate(input(basis, usage))

        then:
        result == expected(USD, 12.00, Set.of(QUANTITY_MISSING))
    }
}
