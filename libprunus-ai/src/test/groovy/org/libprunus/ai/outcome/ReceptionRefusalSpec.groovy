package org.libprunus.ai.outcome

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class ReceptionRefusalSpec extends Specification {
    def "a parser failure following the original header refusal preserves one diagnostic"() {
        given:
        def evidence = EnumSet.noneOf(ObservationProblem)
        def log = new RefusalLogCapture()

        when:
        ReceptionRefusal.HEADER_COUNT.recordIn(evidence)
        ReceptionRefusal.PARSER.recordIn(evidence)

        then:
        evidence == [ObservationProblem.RECEIVE_LIMIT] as Set
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'header count')

        cleanup:
        log?.close()
    }
}
