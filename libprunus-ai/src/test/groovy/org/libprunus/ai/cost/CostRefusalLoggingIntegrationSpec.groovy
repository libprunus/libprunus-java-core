package org.libprunus.ai.cost

import static org.libprunus.ai.cost.CostIssue.VERSION_MISSING
import static org.libprunus.ai.cost.fixture.CostFacts.*
import static org.libprunus.ai.usage.Dimension.OUTPUT

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class CostRefusalLoggingIntegrationSpec extends Specification {
    def "an invalid price emits one amount refusal during rate construction"() {
        given:
        def log = new RefusalLogCapture()

        when:
        rate(OUTPUT, -1.00)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Rate amount must be nonnegative'
        log.assertRefusal(RefusalRule.NONNEGATIVE.label(), 'rate amount')

        cleanup:
        log?.close()
    }

    def "missing price evidence leaves currency and subtotal absent without a refusal event"() {
        given:
        def missing = input(new PriceBasis.Missing(), call([(OUTPUT): 3L]))
        def log = new RefusalLogCapture()

        when:
        def result = Cost.calculate(missing)

        then:
        result.components().isEmpty()
        result.currency().isEmpty()
        result.subtotal().isEmpty()
        result.issues() == Set.of(VERSION_MISSING)
        log.events.isEmpty()

        cleanup:
        log?.close()
    }
}
