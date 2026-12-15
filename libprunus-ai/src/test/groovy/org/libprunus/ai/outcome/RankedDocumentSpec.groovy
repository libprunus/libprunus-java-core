package org.libprunus.ai.outcome

import static org.libprunus.ai.logging.fixture.RefusalLogCapture.PROBE_NUMBER

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class RankedDocumentSpec extends Specification {
    def "a ranked document index of #index refuses and logs one sanitized DEBUG event"() {
        given:
        def log = new RefusalLogCapture(RankedDocument.packageName)

        when:
        new RankedDocument(index, BigDecimal.ONE)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Rank index must be nonnegative'
        log.assertRefusal(RefusalRule.NONNEGATIVE.label(), 'rank index', probe)

        cleanup:
        log?.close()

        where:
        index             || probe
        -PROBE_NUMBER     || PROBE_NUMBER.toString()
        -1                || '-1'
        Integer.MIN_VALUE || '-2147483648'
    }
}
