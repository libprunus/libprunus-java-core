package org.libprunus.ai.usage

import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.usage.Dimension.*
import static org.libprunus.ai.usage.QuantitySource.*
import static org.libprunus.ai.usage.UsageIssue.*

import spock.lang.Specification

class NormalizedUsageSpec extends Specification {

    def "defaults omitted original and derived dimensions independently"() {
        given:
        def builder = NormalizedUsage.builder().writeTierShape(WriteTierShape.ABSENT)
                .quantity(OUTPUT, new Quantity.Reported(13, PROVIDER_FIELD))
                .derivedQuantity(TOTAL_INPUT, new Quantity.Reported(24, DERIVED))

        when:
        def usage = builder.build()

        then:
        usage.quantity(OUTPUT) == new Quantity.Reported(13, PROVIDER_FIELD)
        usage.derivedQuantity(OUTPUT).empty
        usage.quantity(TOTAL_INPUT) == new Quantity.Unreported()
        usage.derivedQuantity(TOTAL_INPUT) == Optional.of(new Quantity.Reported(24, DERIVED))
        usage.writeTierShape() == WriteTierShape.ABSENT
        usage.checks().empty
    }

    def "coalesces checks for the same issue across dimensions"() {
        given:
        def builder = NormalizedUsage.builder().writeTierShape(WriteTierShape.ABSENT)
                .check(new UsageCheck(COUNT_INVALID, Set.of(OUTPUT)))
                .check(new UsageCheck(COUNT_INVALID, Set.of(REASONING)))

        when:
        def usage = builder.build()

        then:
        usage.checks() == [new UsageCheck(COUNT_INVALID, Set.of(OUTPUT, REASONING))]
    }

    def "refuses a write shape contradicted by its tiers or checks (#shape, #tiers, #check)"() {
        given:
        def builder = NormalizedUsage.builder().writeTierShape(shape)
        tiers.each { dimension -> builder.quantity(dimension, new Quantity.Reported(5, PROVIDER_FIELD)) }
        if (check != null) {
            builder.check(check)
        }

        when:
        builder.build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Write tier shape disagrees with usage'

        where:
        shape                            | tiers                                         | check
        WriteTierShape.PARTIAL           | [CACHE_WRITE_FIVE_MINUTES, CACHE_WRITE_ONE_HOUR] | null
        WriteTierShape.COMPLETE          | [CACHE_WRITE_ONE_HOUR]                         | null
        WriteTierShape.COMPLETE          | [CACHE_WRITE_FIVE_MINUTES]                     | null
        WriteTierShape.CONFLICT          | []                                            | new UsageCheck(USAGE_PARTITION_CONFLICT, Set.of(OUTPUT))
        WriteTierShape.INVALID_CONTAINER | []                                            | null
        WriteTierShape.PARTIAL           | []                                            | new UsageCheck(WRITE_CONTAINER_INVALID, Set.of(CACHE_WRITE))
    }

    def "refuses a derived count for an inapplicable dimension"() {
        given:
        def builder = NormalizedUsage.builder().writeTierShape(WriteTierShape.ABSENT)
                .quantity(OUTPUT, new Quantity.NotApplicable())
                .derivedQuantity(OUTPUT, new Quantity.Reported(5, DERIVED))

        when:
        builder.build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'A not-applicable dimension cannot have a derived count'
    }

    def "refuses a complete write breakdown whose total differs from the tiers"() {
        given:
        def builder = NormalizedUsage.builder().writeTierShape(WriteTierShape.COMPLETE)
                .quantity(CACHE_WRITE_FIVE_MINUTES, new Quantity.Reported(5, PROVIDER_FIELD))
                .quantity(CACHE_WRITE_ONE_HOUR, new Quantity.Reported(8, PROVIDER_FIELD))
                .derivedQuantity(CACHE_WRITE, new Quantity.Reported(14, DERIVED))

        when:
        builder.build()

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Complete write tiers must agree with the total'
    }

    def "refuses an observation whose source belongs to the other view (#view)"() {
        given:
        def builder = NormalizedUsage.builder().writeTierShape(WriteTierShape.ABSENT)

        when:
        view.register(builder, quantity)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        view          | quantity                                || message
        View.ORIGINAL | new Quantity.Reported(5, DERIVED)        || 'Derived source in the original view'
        View.DERIVED  | new Quantity.Reported(5, PROVIDER_FIELD) || 'Original source in the derived view'
    }

    def "requires a write-tier shape before building a normalized usage value"() {
        given:
        def builder = NormalizedUsage.builder()

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Write tier shape is required'
    }

    def "retains the first count when a duplicate is supplied to the #view view"() {
        given:
        def builder = NormalizedUsage.builder().writeTierShape(WriteTierShape.ABSENT)
        registerCount(builder, view, 5L)

        when:
        registerCount(builder, view, 8L)

        then:
        def error = thrown(IllegalArgumentException)
        error.message == message

        builder.@original.get(OUTPUT) == original
        Optional.ofNullable(builder.@derived.get(OUTPUT)) == derived

        where:
        view          || message                      | original                                 | derived
        View.ORIGINAL || 'Duplicate original dimension' | new Quantity.Reported(5, PROVIDER_FIELD) | Optional.empty()
        View.DERIVED  || 'Duplicate derived dimension'  | null                                      | Optional.of(new Quantity.Reported(5, DERIVED))
    }

    def "keeps published quantity views fixed when the builder receives a new #view count"() {
        given:
        def builder = NormalizedUsage.builder().writeTierShape(WriteTierShape.ABSENT)
                .quantity(CACHE_READ, new Quantity.Reported(5, PROVIDER_FIELD))
                .derivedQuantity(TOTAL_INPUT, new Quantity.Reported(13, DERIVED))
        def published = builder.build()

        when:
        registerCount(builder, view, 8L)

        then:
        def error = thrown(IllegalStateException)
        error.message == 'The builder has already been used'
        published.quantity(CACHE_READ) == new Quantity.Reported(5, PROVIDER_FIELD)
        published.derivedQuantity(TOTAL_INPUT) == Optional.of(new Quantity.Reported(13, DERIVED))
        published.quantity(OUTPUT) == new Quantity.Unreported()
        published.derivedQuantity(OUTPUT).empty

        where:
        view << View.values()
    }

    def "building normalized usage retains the reported output quantity"() {
        given:
        def builder = NormalizedUsage.builder().writeTierShape(WriteTierShape.ABSENT)
                .quantity(OUTPUT, new Quantity.Reported(5, PROVIDER_FIELD))

        when:
        def usage = builder.build()

        then:
        usage.quantity(OUTPUT) == new Quantity.Reported(5, PROVIDER_FIELD)
    }

    def "refuses to publish normalized usage twice from one builder"() {
        given:
        def builder = spentBuilder(NormalizedUsage.builder().writeTierShape(WriteTierShape.ABSENT)
                .quantity(OUTPUT, new Quantity.Reported(5, PROVIDER_FIELD)))

        when:
        builder.build()

        then:
        def error = thrown(IllegalStateException)
        error.message == 'The builder has already been used'
    }

    private static void registerCount(NormalizedUsage.Builder builder, View view, long value) {
        switch (view) {
            case View.ORIGINAL -> builder.quantity(OUTPUT, new Quantity.Reported(value, PROVIDER_FIELD))
            case View.DERIVED -> builder.derivedQuantity(OUTPUT, new Quantity.Reported(value, DERIVED))
        }
    }

    private enum View {
        ORIGINAL,
        DERIVED

        void register(NormalizedUsage.Builder builder, Quantity.Reported quantity) {
            switch (this) {
                case ORIGINAL:
                    builder.quantity(OUTPUT, quantity)
                    return
                case DERIVED:
                    builder.derivedQuantity(OUTPUT, quantity)
                    return
            }
            throw new AssertionError(this)
        }
    }
}
