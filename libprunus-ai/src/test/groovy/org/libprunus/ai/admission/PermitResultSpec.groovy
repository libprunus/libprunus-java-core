package org.libprunus.ai.admission

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class PermitResultSpec extends Specification {

    def "an acquired result requires a permit and records the required refusal"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        new PermitResult.Acquired(null)

        then:
        def failure = thrown(IllegalArgumentException)
        verifyAll {
            failure.message == 'Large response permit is required'
            log.assertRefusal(RefusalRule.REQUIRED.label(), 'large response permit')
        }

        cleanup:
        log?.close()
    }
}
