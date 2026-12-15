package org.libprunus.ai.request

import org.libprunus.ai.reasoning.ReasoningEffort
import spock.lang.Specification

class ReasoningRequestSpec extends Specification {
    def "distinguishes omitted effort from an explicit NONE at the same summary selection"() {
        given:
        def noEffort = new ReasoningRequest(Optional.empty(), SummarySelection.OMIT)

        when:
        def explicitNone = new ReasoningRequest(Optional.of(ReasoningEffort.NONE), SummarySelection.OMIT)

        then:
        verifyAll {
            noEffort.effort().isEmpty()
            explicitNone.effort() == Optional.of(ReasoningEffort.NONE)
            explicitNone.summary() == noEffort.summary()
            explicitNone != noEffort
        }
    }
}
