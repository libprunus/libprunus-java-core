package org.libprunus.ai.usage

import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE
import static org.libprunus.ai.usage.Dimension.*
import static org.libprunus.ai.usage.QuantitySource.PROVIDER_FIELD
import static org.libprunus.ai.usage.UsageNormalizer.InputPartition.UNVERIFIED
import static org.libprunus.ai.usage.UsageNormalizer.WriteContainer.ABSENT
import static org.libprunus.ai.usage.UsageNormalizer.WriteContainer.OBJECT

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class UsageRefusalLoggingIntegrationSpec extends Specification {
    def "normalization publishes the independent output and records one #rule refusal"() {
        given:
        def builder = UsageNormalizer.builder().inputPartition(UNVERIFIED).writeContainer(ABSENT)
                .number(TOTAL_INPUT, supplied).number(OUTPUT, '17')
        def log = new RefusalLogCapture()

        when:
        def result = builder.build()

        then:
        result.quantity(TOTAL_INPUT) == new Quantity.Unreported()
        result.quantity(OUTPUT) == new Quantity.Reported(17, PROVIDER_FIELD)
        result.checks() == [new UsageCheck(UsageIssue.COUNT_INVALID, Set.of(TOTAL_INPUT))]
        log.assertRefusal(rule, 'total input', supplied)

        cleanup:
        log?.close()

        where:
        supplied                          || rule
        '17-' + PROBE                     || RefusalRule.FORMAT.label()
        '9223372036854775808'             || RefusalRule.OVERFLOW.label()
    }

    def "contradictory write counts retain their reported values and record one conflict"() {
        given:
        def builder = UsageNormalizer.builder().inputPartition(UNVERIFIED).writeContainer(OBJECT)
                .number(CACHE_WRITE, '247').number(CACHE_WRITE_FIVE_MINUTES, '148')
                .number(CACHE_WRITE_ONE_HOUR, '100')
        def log = new RefusalLogCapture()

        when:
        def result = builder.build()

        then:
        result.writeTierShape() == WriteTierShape.CONFLICT
        result.quantity(CACHE_WRITE) == new Quantity.Reported(247, PROVIDER_FIELD)
        result.derivedQuantity(CACHE_WRITE).isEmpty()
        log.assertRefusal(RefusalRule.CONFLICT.label(), 'cache write', '247', '148', '100')

        cleanup:
        log?.close()
    }

    def "unreported usage stays absent and emits no refusal event"() {
        given:
        def builder = UsageNormalizer.builder().inputPartition(UNVERIFIED).writeContainer(ABSENT)
                .number(OUTPUT, '17')
        def log = new RefusalLogCapture()

        when:
        def result = builder.build()

        then:
        result.quantity(TOTAL_INPUT) == new Quantity.Unreported()
        result.quantity(OUTPUT) == new Quantity.Reported(17, PROVIDER_FIELD)
        result.checks().isEmpty()
        log.events.isEmpty()

        cleanup:
        log?.close()
    }
}
