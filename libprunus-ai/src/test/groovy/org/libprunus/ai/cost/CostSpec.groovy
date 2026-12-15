package org.libprunus.ai.cost

import static org.libprunus.ai.cost.CostIssue.*
import static org.libprunus.ai.cost.RateUnit.ONE
import static org.libprunus.ai.cost.fixture.CostFacts.*
import static org.libprunus.ai.usage.Dimension.*
import static org.libprunus.ai.usage.QuantitySource.*

import org.libprunus.ai.identity.Operation
import org.libprunus.ai.usage.Quantity
import org.libprunus.ai.usage.QuantitySource
import org.libprunus.ai.usage.UsageCheck
import org.libprunus.ai.usage.UsageIssue
import org.libprunus.ai.usage.WriteTierShape
import spock.lang.Specification

class CostSpec extends Specification {

    def "matches the entire pinned schedule identity and requires a verified profile (#difference)"() {
        given:
        def basis = pinned(schedule(terms([rate(OUTPUT, 2.00)])))
        def priced = input(basis, call([(OUTPUT): 3L]), match(overrides), verified)

        when:
        def result = Cost.calculate(priced)

        then:
        result.currency() == Optional.of(USD)
        result.subtotal().orElse(null) == amount
        result.issues() == issues
        verifyComponents(result.components(), expectedItems)

        where:
        difference   | overrides                       | verified || amount | issues | expectedItems
        'none'       | [:]                             | true     || 6.00   | Set.of() | [[OUTPUT, 3G, 6.00, Set.of()]]
        'model'      | [model: 'other-model']          | true     || null   | Set.of(RATE_MISSING) | []
        'revision'   | [revision: 'revision-b']       | true     || null   | Set.of(RATE_MISSING) | []
        'operation'  | [operation: Operation.EMBED]    | true     || null   | Set.of(RATE_MISSING) | []
        'processing' | [processing: 'expedited']       | true     || null   | Set.of(RATE_MISSING) | []
        'region'     | [region: 'region-b']            | true     || null   | Set.of(RATE_MISSING) | []
        'rule'       | [rule: 'billing-b']             | true     || null   | Set.of(RATE_MISSING) | []
        'profile'    | [:]                             | false    || null   | Set.of(PROFILE_UNVERIFIED) | []
    }

    def "selects the inclusive context threshold or the specified missing-context outcome (#caseName)"() {
        given:
        def basis = pinned(banded(terms([rate(OUTPUT, 2.00)]),
                [(SMALL): terms([rate(ORDINARY_INPUT, 1.00)]), (LARGE): terms([rate(ORDINARY_INPUT, 3.00)])],
                fallback).build())
        def counts = [(ORDINARY_INPUT): 4L, (OUTPUT): 3L]
        if (datum != null) {
            counts[TOTAL_INPUT] = datum
        }

        when:
        def result = Cost.calculate(input(basis, call(counts)))

        then:
        result.currency() == Optional.of(USD)
        result.subtotal().orElseThrow() == amount
        result.issues() == issues
        verifyComponents(result.components(), expectedItems)

        where:
        caseName            | datum                                  | fallback                          || amount | issues | expectedItems
        'below first band'  | 99L                                    | new MissingContextBand.Unpriced() || 10.00  | Set.of() | [[OUTPUT, 3G, 6.00, Set.of()], [ORDINARY_INPUT, 4G, 4.00, Set.of()]]
        'at first band'     | 100L                                   | new MissingContextBand.Unpriced() || 10.00  | Set.of() | [[OUTPUT, 3G, 6.00, Set.of()], [ORDINARY_INPUT, 4G, 4.00, Set.of()]]
        'above first band'  | 101L                                   | new MissingContextBand.Unpriced() || 18.00  | Set.of() | [[OUTPUT, 3G, 6.00, Set.of()], [ORDINARY_INPUT, 4G, 12.00, Set.of()]]
        'at final band'     | 200L                                   | new MissingContextBand.Unpriced() || 18.00  | Set.of() | [[OUTPUT, 3G, 6.00, Set.of()], [ORDINARY_INPUT, 4G, 12.00, Set.of()]]
        'above final band'  | 201L                                   | new MissingContextBand.Fixed(SMALL)|| 6.00   | Set.of(RATE_MISSING) | [[OUTPUT, 3G, 6.00, Set.of()]]
        'fixed fallback'    | null                                   | new MissingContextBand.Fixed(LARGE)|| 18.00 | Set.of() | [[OUTPUT, 3G, 6.00, Set.of()], [ORDINARY_INPUT, 4G, 12.00, Set.of()]]
        'unpriced fallback' | null                                   | new MissingContextBand.Unpriced() || 6.00   | Set.of(QUANTITY_MISSING) | [[OUTPUT, 3G, 6.00, Set.of()]]
        'ineligible source' | new Quantity.Reported(0, VERIFIED_ZERO)| new MissingContextBand.Fixed(LARGE)|| 18.00 | Set.of() | [[OUTPUT, 3G, 6.00, Set.of()], [ORDINARY_INPUT, 4G, 12.00, Set.of()]]
    }

    def "distinguishes each pricing issue while retaining independent known charges (#scenario)"() {
        given:
        when:
        def result = Cost.calculate(input(basis, call(counts, [(ORDINARY_INPUT): 25L], WriteTierShape.ABSENT, checks)))

        then:
        result.currency().orElse(null) == expectedCurrency
        result.subtotal().orElse(null) == amount
        result.issues() == issues
        verifyComponents(result.components(), expectedItems)

        where:
        scenario | basis | counts | checks || expectedCurrency | amount | issues | expectedItems
        'complete' | inputPrice(0.10, USD, Set.of(PROVIDER_FIELD)) | [(OUTPUT): 2L, (ORDINARY_INPUT): 30L] | [] || USD | 5.50 | Set.of() | [[OUTPUT, 2G, 2.50, Set.of()], [ORDINARY_INPUT, 30G, 3.00, Set.of()]]
        'no version' | new PriceBasis.Missing() | [(OUTPUT): 2L, (ORDINARY_INPUT): 30L] | [] || null | null | Set.of(VERSION_MISSING) | []
        'no currency' | inputPrice(0.10, null, Set.of(PROVIDER_FIELD)) | [(OUTPUT): 2L, (ORDINARY_INPUT): 30L] | [] || null | null | Set.of(CURRENCY_MISSING) | []
        'no rate' | inputPrice(null, USD, Set.of(PROVIDER_FIELD)) | [(OUTPUT): 2L, (ORDINARY_INPUT): 30L] | [] || USD | 2.50 | Set.of(RATE_MISSING) | [[OUTPUT, 2G, 2.50, Set.of()], [ORDINARY_INPUT, 30G, null, Set.of(RATE_MISSING)]]
        'no quantity' | inputPrice(0.10, USD, Set.of(PROVIDER_FIELD)) | [(OUTPUT): 2L] | [] || USD | 2.50 | Set.of(QUANTITY_MISSING) | [[OUTPUT, 2G, 2.50, Set.of()], [ORDINARY_INPUT, null, null, Set.of(QUANTITY_MISSING)]]
        'joint conflict' | inputPrice(0.10, USD, Set.of(PROVIDER_FIELD, DERIVED)) | [(OUTPUT): 2L, (ORDINARY_INPUT): 30L] | [new UsageCheck(UsageIssue.USAGE_PARTITION_CONFLICT, Set.of(ORDINARY_INPUT))] || USD | 2.50 | Set.of(JOINT_QUANTITY_CONFLICT) | [[OUTPUT, 2G, 2.50, Set.of()], [ORDINARY_INPUT, null, null, Set.of(JOINT_QUANTITY_CONFLICT)]]
        'zero rate' | inputPrice(0.00, USD, Set.of(PROVIDER_FIELD)) | [(OUTPUT): 2L] | [] || USD | 2.50 | Set.of() | [[OUTPUT, 2G, 2.50, Set.of()], [ORDINARY_INPUT, null, 0.00, Set.of()]]
        'conflicted zero' | inputPrice(0.00, USD, Set.of(PROVIDER_FIELD, DERIVED)) | [(OUTPUT): 2L, (ORDINARY_INPUT): 30L] | [new UsageCheck(UsageIssue.USAGE_PARTITION_CONFLICT, Set.of(ORDINARY_INPUT))] || USD | 2.50 | Set.of(JOINT_QUANTITY_CONFLICT) | [[OUTPUT, 2G, 2.50, Set.of()], [ORDINARY_INPUT, null, null, Set.of(JOINT_QUANTITY_CONFLICT)]]
    }

    private static PriceBasis inputPrice(BigDecimal coefficient, Currency currency, Set<QuantitySource> eligible) {
        pinned(schedule(terms([rate(OUTPUT, 1.25), rate(ORDINARY_INPUT, coefficient, ONE, eligible)])), currency)
    }

    private static void verifyComponents(List<CostResult.Component> components, List<List> expectedItems) {
        if (expectedItems.empty) {
            assert components.empty
            return
        }
        assert !components.empty
        assert components.size() == expectedItems.size()
        components.eachWithIndex { component, index ->
            def (dimension, quantity, amount, issues) = expectedItems[index]
            assert component.dimension() == dimension
            assert component.quantity().orElse(null) == quantity
            assert component.amount().orElse(null) == amount
            assert component.issues() == issues
        }
    }
}
