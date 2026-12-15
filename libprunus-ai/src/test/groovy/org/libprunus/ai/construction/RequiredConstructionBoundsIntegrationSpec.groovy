package org.libprunus.ai.construction

import org.libprunus.ai.cost.PriceMatch
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.routing.EndpointRegistration
import org.libprunus.ai.routing.SlotRegistration
import org.libprunus.ai.wire.FrozenRequest
import org.libprunus.ai.wire.Header
import spock.lang.Specification

class RequiredConstructionBoundsIntegrationSpec extends Specification {
    def "#entry refuses missing construction bounds with one required-field event"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)
        ConstructionBounds missingBounds = null

        when:
        entry.create(missingBounds)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Construction bounds are required'
            log.assertRefusal(RefusalRule.REQUIRED.label(), 'construction bounds')
        }

        cleanup:
        log?.close()

        where:
        entry << Entry.values()
    }

    private enum Entry {
        ENDPOINT_REGISTRATION, EXCLUSIVE_LIMIT, FROZEN_REQUEST, HEADER, PRICE_MATCH

        void create(ConstructionBounds bounds) {
            switch (this) {
                case ENDPOINT_REGISTRATION -> EndpointRegistration.builder(bounds)
                case EXCLUSIVE_LIMIT -> SlotRegistration.ExclusiveLimit.builder(bounds)
                case FROZEN_REQUEST -> FrozenRequest.builder(bounds)
                case HEADER -> Header.builder(bounds)
                case PRICE_MATCH -> PriceMatch.builder(bounds)
            }
        }
    }
}
