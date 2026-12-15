package org.libprunus.ai.routing

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withIdentifierLength

import org.libprunus.ai.identity.BackendId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class PhysicalSlotSpec extends Specification {

    def "slot zero is valid for an identified backend without a refusal"() {
        given:
        def backend = new BackendId('paper-kite-backend')
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        new PhysicalSlot(backend, 0)

        then:
        noExceptionThrown()
        log.events.isEmpty()

        cleanup:
        log?.close()
    }

    def "a physical slot refuses #invalid with its field diagnostic"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        new PhysicalSlot(backend, number)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'Invalid physical slot'
            log.assertRefusal(rule.label(), 'physical slot')
        }

        cleanup:
        log?.close()

        where:
        invalid             | backend                             | number || rule
        'a negative number' | new BackendId('paper-kite-backend') | -1     || RefusalRule.INVALID_INPUT
        'a missing backend' | null                                | 0      || RefusalRule.REQUIRED
    }

    def "the backend identity survives physical-slot construction at its configured #cap unit limit"() {
        given:
        def bounds = withIdentifierLength(cap)
        def text = 'R' * cap
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        new PhysicalSlot(new BackendId(text, bounds), 0)

        then:
        noExceptionThrown()
        log.events.isEmpty()

        cleanup:
        log?.close()

        where:
        cap << [32, 257]
    }

    def "the configured backend identifier refuses the first unit over #cap"() {
        given:
        def bounds = withIdentifierLength(cap)
        def text = 'R' * (cap + 1)

        when:
        new BackendId(text, bounds)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid registered identifier'

        where:
        cap << [32, 257]
    }
}
