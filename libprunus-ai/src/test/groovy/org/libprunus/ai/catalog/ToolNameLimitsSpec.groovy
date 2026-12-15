package org.libprunus.ai.catalog

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems

import org.libprunus.ai.identity.ToolNamingRuleId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class ToolNameLimitsSpec extends Specification {
    def "accepts all registered rules at the configured item limit"() {
        given:
        def bounds = withItems(2)
        def first = new ToolNamingRuleId('lookup')
        def second = new ToolNamingRuleId('inspect')

        when:
        def limits = ToolNameLimits.builder(bounds).add(first, 64).add(second, 80).build()

        then:
        limits.limit(first) == 64
        limits.limit(second) == 80
    }

    def "refuses an additional rule at capacity and retains the accepted rule"() {
        given:
        def accepted = new ToolNamingRuleId('lookup')
        def excess = new ToolNamingRuleId('inspect')
        def builder = ToolNameLimits.builder(withItems(1)).add(accepted, 64)
        def log = new RefusalLogCapture()

        when:
        builder.add(excess, 80)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Collection exceeds the construction item limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'tool naming limits')

        when:
        def limits = builder.build()

        then:
        limits.limit(accepted) == 64

        when:
        limits.limit(excess)

        then:
        def missing = thrown(IllegalArgumentException)
        missing.message == 'Tool naming rule is not registered'

        cleanup:
        log?.close()
    }
}
