package org.libprunus.ai.cost

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class CostBuilderLifecycleIntegrationSpec extends Specification {
    def "#scenario spends the builder even when its first build fails"() {
        given:
        def builder = scenario.incomplete()
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        builder.build()

        then:
        def initial = thrown(RuntimeException)
        initial.class == expectedType
        initial.message == message
        int initialRefusalCount = log.events.size()

        when:
        builder.build()

        then:
        def repeat = thrown(IllegalStateException)
        repeat.message == 'The builder has already been used'
        log.events.size() == initialRefusalCount + 1
        log.events.last().argumentArray.toList() == [RefusalRule.BUILDER_LIFECYCLE.label(), subject]

        cleanup:
        log?.close()

        where:
        scenario             || expectedType             | message                          | subject
        BuilderKind.INPUT    || IllegalArgumentException | 'Pricing is required'            | 'cost input'
        BuilderKind.RESULT   || IllegalStateException    | 'A subtotal requires a currency' | 'cost result'
        BuilderKind.MATCH    || IllegalArgumentException | 'Model key is required'          | 'price match'
        BuilderKind.SCHEDULE || IllegalArgumentException | 'Price match is required'        | 'price schedule'
        BuilderKind.VERSION  || IllegalArgumentException | 'Identity is required'           | 'price version'
        BuilderKind.TERMS    || IllegalArgumentException | 'Write accounting is required'   | 'pricing terms'
    }

    private enum BuilderKind {
        INPUT, RESULT, MATCH, SCHEDULE, VERSION, TERMS

        Object incomplete() {
            switch (this) {
                case INPUT -> CostInput.builder()
                case RESULT -> CostResult.builder().subtotal(1.00)
                case MATCH -> PriceMatch.builder()
                case SCHEDULE -> PriceSchedule.builder()
                case VERSION -> PriceVersion.builder()
                case TERMS -> PricingTerms.builder()
            }
        }
    }
}
