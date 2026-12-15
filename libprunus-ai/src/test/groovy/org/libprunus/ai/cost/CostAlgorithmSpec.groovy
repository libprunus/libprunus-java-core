package org.libprunus.ai.cost

import static org.libprunus.ai.cost.CostIssue.JOINT_QUANTITY_CONFLICT
import static org.libprunus.ai.cost.CostIssue.QUANTITY_MISSING
import static org.libprunus.ai.cost.CostIssue.RATE_MISSING
import static org.libprunus.ai.cost.Overlap.*
import static org.libprunus.ai.cost.RateUnit.ONE
import static org.libprunus.ai.cost.WriteAccounting.*
import static org.libprunus.ai.cost.fixture.CostFacts.*
import static org.libprunus.ai.usage.Dimension.*
import static org.libprunus.ai.usage.QuantitySource.*
import static org.libprunus.ai.usage.fixture.MeteringFacts.*

import org.libprunus.ai.usage.Quantity
import org.libprunus.ai.usage.UsageNormalizer
import org.libprunus.ai.usage.UsageNormalizer.InputPartition
import org.libprunus.ai.usage.UsageNormalizer.WriteContainer
import spock.lang.Specification

class CostAlgorithmSpec extends Specification {

    def "prefers an eligible original quantity and uses an eligible derived value as fallback (#scenario)"() {
        given:
        def basis = pinned(schedule(terms([rate(ORDINARY_INPUT, 1.25, ONE, eligible)])))
        def totals = [total(ORDINARY_INPUT, 10, coverageOfOriginal, DERIVED)]
        if (original != null) {
            totals.add(total(ORDINARY_INPUT, original.value() * 2G, coverageOfOriginal, original.source()))
        }
        def counts = [:]
        if (original != null) {
            counts[ORDINARY_INPUT] = original
        }
        def usage = group(2, totals).build()

        when:
        def callCost = Cost.calculate(input(basis, call(counts, [(ORDINARY_INPUT): 5L])))
        def groupCost = Cost.calculate(input(basis, new Metering.Group(usage, new ContextSelection.NoPricedBand())))

        then:
        callCost.currency() == Optional.of(USD)
        callCost.subtotal().orElse(null) == amount
        callCost.issues() == issues
        groupCost.currency() == callCost.currency()
        groupCost.subtotal().orElse(null) == groupAmount
        groupCost.issues() == callCost.issues()

        where:
        scenario          | original                                 | coverageOfOriginal | eligible                         || amount | groupAmount | issues
        'original first'  | new Quantity.Reported(8, PROVIDER_FIELD) | coverage(2) | Set.of(PROVIDER_FIELD, DERIVED)  || 10.00  | 20.00 | Set.of()
        'derived only'    | new Quantity.Reported(8, PROVIDER_FIELD) | coverage(2) | Set.of(DERIVED)                  || 6.25   | 12.50 | Set.of()
        'verified zero'   | new Quantity.Reported(0, VERIFIED_ZERO)  | coverage(2) | Set.of(VERIFIED_ZERO, DERIVED)   || 0.00   | 0.00 | Set.of()
        'unreported original'| null                                     | coverage(0, 2) | Set.of(DERIVED)                  || 6.25   | 12.50 | Set.of()
        'no eligible'     | null                                     | coverage(0, 2) | Set.of(PROVIDER_FIELD)           || null   | null | Set.of(QUANTITY_MISSING)
    }

    def "keeps only independent charges when reported cache parts exceed total input"() {
        given:
        def normalized = UsageNormalizer.builder().inputPartition(InputPartition.TOTAL_INCLUDES_DISJOINT_CACHE)
                .writeContainer(WriteContainer.ABSENT).number(TOTAL_INPUT, '100').number(CACHE_READ, '80')
                .number(CACHE_WRITE, '40').number(OUTPUT, '7').build()
        def basis = pinned(schedule(terms([rate(ORDINARY_INPUT, 1.25, ONE, Set.of(DERIVED)),
                                          rate(OUTPUT, 2.00)])))

        when:
        def result = Cost.calculate(input(basis, new Metering.Call(normalized)))

        then:
        result.currency() == Optional.of(USD)
        result.subtotal().orElseThrow() == 14.00
        result.issues() == Set.of(JOINT_QUANTITY_CONFLICT)
    }

    def "charges each ordinary and write partition once under the matching accounting rule (#accounting)"() {
        given:
        def basis = pinned(schedule(terms([rate(base, 0.10), rate(CACHE_WRITE, 0.25)], accounting)))
        def usage = call([(TOTAL_INPUT): 15L, (ORDINARY_INPUT): 10L, (CACHE_WRITE): 5L])

        when:
        def result = Cost.calculate(input(basis, usage))

        then:
        result.currency() == Optional.of(USD)
        result.subtotal().orElseThrow() == 2.25
        result.issues().empty

        where:
        accounting          | base
        ADDED_TO_ORDINARY   | ORDINARY_INPUT
        REPLACES_ORDINARY   | TOTAL_INPUT
    }

    def "charges reasoning separately only when the terms declare separate output accounting (#reasoning)"() {
        given:
        def basis = pinned(schedule(terms([rate(OUTPUT, 0.50), reasoningRate], ADDED_TO_ORDINARY, reasoning)))
        def usage = call([(OUTPUT): 10L, (REASONING): 3L])

        when:
        def result = Cost.calculate(input(basis, usage))

        then:
        result.currency() == Optional.of(USD)
        result.subtotal().orElseThrow() == amount
        result.issues().empty

        where:
        reasoning | reasoningRate                                                  || amount
        INCLUDED  | new Rate(selection(REASONING), Optional.empty(), RateMode.INCLUDED) || 5.00
        SEPARATE  | rate(REASONING, 0.30)                                            || 5.90
    }

    def "applies the full input rate when replacement terms declare no write charges"() {
        given:
        def basis = pinned(schedule(terms([rate(TOTAL_INPUT, 1.00)], REPLACES_ORDINARY)))
        def usage = call([(TOTAL_INPUT): 15L, (CACHE_WRITE): 5L])

        when:
        def result = Cost.calculate(input(basis, usage))

        then:
        result == expected(USD, 15.00)
    }

    def "uses the pre-proven group context instead of selecting from the aggregated context magnitude (#context)"() {
        given:
        def bands = [(SMALL): terms([rate(ORDINARY_INPUT, 1.00)]), (LARGE): terms([rate(ORDINARY_INPUT, 3.00)])]
        def basis = pinned(banded(terms([rate(OUTPUT, 2.00)]), bands, missing).build())
        def totals = [total(ORDINARY_INPUT, 8, coverage(2)), total(OUTPUT, 6, coverage(2))]
        if (context instanceof ContextSelection.Selected) {
            totals.add(total(TOTAL_INPUT, 200, coverage(2)))
        }

        when:
        def result = Cost.calculate(input(basis, new Metering.Group(group(2, totals).build(), context)))

        then:
        result.currency() == Optional.of(USD)
        result.subtotal().orElseThrow() == amount
        result.issues() == issues

        where:
        missing                           | context                              || amount | issues
        new MissingContextBand.Unpriced() | new ContextSelection.Selected(SMALL) || 20.00  | Set.of()
        new MissingContextBand.Fixed(LARGE)| new ContextSelection.Fallback(LARGE)|| 36.00  | Set.of()
        new MissingContextBand.Fixed(LARGE)| new ContextSelection.Fallback(SMALL)|| 12.00  | Set.of(RATE_MISSING)
        new MissingContextBand.Unpriced() | new ContextSelection.Fallback(SMALL)|| 12.00  | Set.of(QUANTITY_MISSING)
        new MissingContextBand.Unpriced() | new ContextSelection.Selected(new ContextBand('other')) || 12.00 | Set.of(RATE_MISSING)
        new MissingContextBand.Unpriced() | new ContextSelection.NoPricedBand()       || 12.00  | Set.of(QUANTITY_MISSING)
    }
}
