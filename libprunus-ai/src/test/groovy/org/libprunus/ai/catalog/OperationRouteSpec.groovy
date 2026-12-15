package org.libprunus.ai.catalog

import org.libprunus.ai.identity.Delivery
import org.libprunus.ai.identity.Operation
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class OperationRouteSpec extends Specification {
    private static final ProcessingId PROCESSING = new ProcessingId('kite-processing')

    def "a complete operation route is accepted without a refusal"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        new OperationRoute(Operation.GENERATE, Delivery.SINGLE, PROCESSING)

        then:
        noExceptionThrown()
        log.events.isEmpty()

        cleanup:
        log?.close()
    }

    def "a missing #subject refuses an operation route"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        new OperationRoute(operation, delivery, processing)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == message
            log.assertRefusal(RefusalRule.REQUIRED.label(), subject)
        }

        cleanup:
        log?.close()

        where:
        operation          | delivery        | processing || subject               | message
        null               | Delivery.SINGLE | PROCESSING || 'route operation'     | 'Route operation is required'
        Operation.GENERATE | null            | PROCESSING || 'route delivery'      | 'Route delivery is required'
        Operation.GENERATE | Delivery.SINGLE | null       || 'processing identity' | 'Processing identity is required'
    }
}
