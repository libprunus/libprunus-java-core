package org.libprunus.ai.cost

import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.cost.CostIssue.QUANTITY_MISSING
import static org.libprunus.ai.cost.fixture.CostFacts.*

import spock.lang.Specification

class CostResultSpec extends Specification {

    def "defaults absent currency, absent subtotal and an empty issue set"() {
        given:
        def builder = CostResult.builder()

        when:
        def result = builder.build()

        then:
        result.currency().empty
        result.subtotal().empty
        result.issues().empty
    }

    def "compares named results by currency, subtotal and issues"() {
        given:
        def result = expected(USD, 0.00, Set.of(QUANTITY_MISSING))

        when:
        def equal = expected(USD, 0.00, Set.of(QUANTITY_MISSING))

        then:
        result == equal
        result.hashCode() == equal.hashCode()
        result != expected(EUR, 0.00, Set.of(QUANTITY_MISSING))
        result != expected(USD, null, Set.of(QUANTITY_MISSING))
        result != expected(USD, 0.00)
        !result.equals(0.00)
    }

    def "canonicalizes equal subtotals supplied at different scales"() {
        given:
        def result = expected(USD, 300.00, Set.of(QUANTITY_MISSING))

        when:
        def equivalent = expected(USD, new BigDecimal('300'), Set.of(QUANTITY_MISSING))

        then:
        result == equivalent
        result.hashCode() == equivalent.hashCode()
        result.subtotal() == equivalent.subtotal()
        result.subtotal().orElseThrow() == 300.00
        result != expected(USD, 300.01, Set.of(QUANTITY_MISSING))
    }

    def "refuses an amount without currency"() {
        given:
        def builder = CostResult.builder().subtotal(0.00)

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'A subtotal requires a currency'
    }

    def "building a cost result retains its currency and subtotal"() {
        given:
        def builder = CostResult.builder().currency(USD).subtotal(3.50)

        when:
        def original = builder.build()

        then:
        original == expected(USD, 3.50)
    }

    def "refuses to publish a cost result twice from one builder"() {
        given:
        def builder = spentBuilder(CostResult.builder().currency(USD).subtotal(3.50))

        when:
        builder.build()

        then:
        def error = thrown(IllegalStateException)
        error.message == 'The builder has already been used'
    }
}
