package org.libprunus.ai.usage

import static org.libprunus.ai.usage.Dimension.*
import static org.libprunus.ai.usage.QuantitySource.*
import static org.libprunus.ai.usage.UsageIssue.*

import org.libprunus.ai.usage.UsageNormalizer.InputPartition
import org.libprunus.ai.usage.UsageNormalizer.WriteContainer
import spock.lang.Specification

class NormalizedUsageAlgorithmSpec extends Specification {

    def "flags a reported write tier when the write total is inapplicable (#tier)"() {
        given:
        def builder = UsageNormalizer.builder().inputPartition(InputPartition.ORDINARY_EXCLUDES_DISJOINT_CACHE)
                .writeContainer(WriteContainer.OBJECT)
                .number(ORDINARY_INPUT, '10').notApplicable(CACHE_READ).notApplicable(CACHE_WRITE)
                .number(tier, '5')

        when:
        def result = builder.build()

        then:
        result.writeTierShape() == WriteTierShape.CONFLICT
        result.quantity(CACHE_WRITE) == new Quantity.NotApplicable()
        result.quantity(tier) == new Quantity.Reported(5, PROVIDER_FIELD)
        result.checks() == [new UsageCheck(USAGE_PARTITION_CONFLICT,
                Set.of(CACHE_WRITE, CACHE_WRITE_FIVE_MINUTES, CACHE_WRITE_ONE_HOUR))]
        result.derivedQuantity(CACHE_WRITE).empty
        result.derivedQuantity(TOTAL_INPUT).empty

        where:
        tier << [CACHE_WRITE_FIVE_MINUTES, CACHE_WRITE_ONE_HOUR]
    }

    def "preserves both write tiers when their sum overflows with #scenario"() {
        given:
        def builder = UsageNormalizer.builder().inputPartition(InputPartition.ORDINARY_EXCLUDES_DISJOINT_CACHE)
                .writeContainer(WriteContainer.OBJECT)
                .number(ORDINARY_INPUT, '10').notApplicable(CACHE_READ)
                .number(CACHE_WRITE_FIVE_MINUTES, Long.MAX_VALUE.toString()).number(CACHE_WRITE_ONE_HOUR, '1')
        if (reportedTotal != null) {
            builder.number(CACHE_WRITE, reportedTotal)
        }

        when:
        def result = builder.build()

        then:
        result.writeTierShape() == shape
        result.quantity(CACHE_WRITE) == total
        result.quantity(CACHE_WRITE_FIVE_MINUTES) == new Quantity.Reported(Long.MAX_VALUE, PROVIDER_FIELD)
        result.quantity(CACHE_WRITE_ONE_HOUR) == new Quantity.Reported(1, PROVIDER_FIELD)
        result.checks() == [check]
        result.derivedQuantity(CACHE_WRITE).empty
        result.derivedQuantity(TOTAL_INPUT).empty

        where:
        scenario           | reportedTotal || shape                   | total                                  | check
        'no total'         | null          || WriteTierShape.COMPLETE | new Quantity.Unreported()              | new UsageCheck(DERIVED_COUNT_OUT_OF_RANGE, Set.of(CACHE_WRITE))
        'a reported total' | '0'           || WriteTierShape.CONFLICT | new Quantity.Reported(0, PROVIDER_FIELD) | new UsageCheck(USAGE_PARTITION_CONFLICT, Set.of(CACHE_WRITE, CACHE_WRITE_FIVE_MINUTES, CACHE_WRITE_ONE_HOUR))
    }

    def "derives input only from the verified partition and eligible cache observations (#scenario)"() {
        given:
        def builder = UsageNormalizer.builder().inputPartition(partition).writeContainer(WriteContainer.ABSENT)
                .number(input, primary).number(CACHE_READ, read).number(OUTPUT, '17')
        if (write != null) {
            builder.number(CACHE_WRITE, write)
        }

        when:
        def result = builder.build()

        then:
        result.quantity(input) == new Quantity.Reported(Long.parseLong(primary), PROVIDER_FIELD)
        result.quantity(target) == new Quantity.Unreported()
        result.derivedQuantity(target).orElse(null) == derived
        result.checks()*.issue() == issues
        result.checks().every { it.affected().contains(target) && !it.affected().contains(OUTPUT) }
        result.quantity(OUTPUT) == new Quantity.Reported(17, PROVIDER_FIELD)

        where:
        scenario              | partition                                         | input          | primary               | read | write || target         | derived          | issues
        'exact subtraction'   | InputPartition.TOTAL_INCLUDES_DISJOINT_CACHE      | TOTAL_INPUT    | '120'                 | '80' | '40'  || ORDINARY_INPUT | new Quantity.Reported(0L, DERIVED)             | []
        'positive remainder'  | InputPartition.TOTAL_INCLUDES_DISJOINT_CACHE      | TOTAL_INPUT    | '121'                 | '80' | '40'  || ORDINARY_INPUT | new Quantity.Reported(1L, DERIVED)             | []
        'read exceeds input'  | InputPartition.TOTAL_INCLUDES_DISJOINT_CACHE      | TOTAL_INPUT    | '79'                  | '80' | '0'   || ORDINARY_INPUT | null           | [USAGE_PARTITION_CONFLICT]
        'incompatible parts'  | InputPartition.TOTAL_INCLUDES_DISJOINT_CACHE      | TOTAL_INPUT    | '100'                 | '80' | '40'  || ORDINARY_INPUT | null           | [USAGE_PARTITION_CONFLICT]
        'maximum sum'         | InputPartition.ORDINARY_EXCLUDES_DISJOINT_CACHE   | ORDINARY_INPUT | '9223372036854775805' | '1'  | '1'   || TOTAL_INPUT    | new Quantity.Reported(Long.MAX_VALUE, DERIVED) | []
        'read over the bound' | InputPartition.ORDINARY_EXCLUDES_DISJOINT_CACHE   | ORDINARY_INPUT | '9223372036854775807' | '1'  | '0'   || TOTAL_INPUT    | null           | [DERIVED_COUNT_OUT_OF_RANGE]
        'sum over the bound'  | InputPartition.ORDINARY_EXCLUDES_DISJOINT_CACHE   | ORDINARY_INPUT | '9223372036854775806' | '1'  | '1'   || TOTAL_INPUT    | null           | [DERIVED_COUNT_OUT_OF_RANGE]
        'unreported write'    | InputPartition.ORDINARY_EXCLUDES_DISJOINT_CACHE   | ORDINARY_INPUT | '100'                 | '80' | null  || TOTAL_INPUT    | null           | []
        'unverified assembly' | InputPartition.UNVERIFIED                       | ORDINARY_INPUT | '100'                 | '80' | '40'  || TOTAL_INPUT    | null           | []
    }

    def "keeps the reported #target and checks it against the derived partition (#supplied)"() {
        given:
        def builder = UsageNormalizer.builder().inputPartition(partition).writeContainer(WriteContainer.ABSENT)
                .number(input, primary).number(target, supplied)
                .number(CACHE_READ, '2').number(CACHE_WRITE, '3')

        when:
        def result = builder.build()

        then:
        result.quantity(target) == new Quantity.Reported(Long.parseLong(supplied), PROVIDER_FIELD)
        result.derivedQuantity(target).empty
        result.checks() == checks

        where:
        partition                                       | input          | primary | target         | supplied || checks
        InputPartition.TOTAL_INCLUDES_DISJOINT_CACHE    | TOTAL_INPUT    | '12'    | ORDINARY_INPUT | '7'      || []
        InputPartition.TOTAL_INCLUDES_DISJOINT_CACHE    | TOTAL_INPUT    | '12'    | ORDINARY_INPUT | '8'      || [partitionConflict()]
        InputPartition.ORDINARY_EXCLUDES_DISJOINT_CACHE | ORDINARY_INPUT | '7'     | TOTAL_INPUT    | '12'     || []
        InputPartition.ORDINARY_EXCLUDES_DISJOINT_CACHE | ORDINARY_INPUT | '7'     | TOTAL_INPUT    | '11'     || [partitionConflict()]
    }

    def "leaves total input without a derived value when #scenario"() {
        given:
        def builder = UsageNormalizer.builder().inputPartition(InputPartition.ORDINARY_EXCLUDES_DISJOINT_CACHE)
                .writeContainer(WriteContainer.ABSENT).number(CACHE_WRITE, '1')
        observations.each { dimension, count -> builder.number(dimension, count) }
        if (inapplicable) {
            builder.notApplicable(TOTAL_INPUT)
        }

        when:
        def result = builder.build()

        then:
        result.quantity(TOTAL_INPUT) == total
        result.derivedQuantity(TOTAL_INPUT).empty
        result.quantity(CACHE_WRITE) == new Quantity.Reported(1, PROVIDER_FIELD)
        result.checks().empty

        where:
        scenario               | observations                                | inapplicable || total
        'ordinary is missing'  | [(CACHE_READ): '2']                        | false        || new Quantity.Unreported()
        'cache read is missing'| [(ORDINARY_INPUT): '7']                    | false        || new Quantity.Unreported()
        'total is inapplicable'| [(ORDINARY_INPUT): '7', (CACHE_READ): '2'] | true         || new Quantity.NotApplicable()
    }

    private static UsageCheck partitionConflict() {
        new UsageCheck(USAGE_PARTITION_CONFLICT, Set.of(TOTAL_INPUT, ORDINARY_INPUT, CACHE_READ, CACHE_WRITE))
    }
}
