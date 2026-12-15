package org.libprunus.ai.reasoning

import spock.lang.Specification

class ReasoningEffortSpec extends Specification {

    def "reasoning effort values contain exactly NONE, MINIMAL, LOW, MEDIUM, HIGH, XHIGH, and MAX in declaration order"() {
        given:
        def expected = [
            ReasoningEffort.NONE, ReasoningEffort.MINIMAL, ReasoningEffort.LOW, ReasoningEffort.MEDIUM,
            ReasoningEffort.HIGH, ReasoningEffort.XHIGH, ReasoningEffort.MAX
        ]

        when:
        def efforts = ReasoningEffort.values().toList()

        then:
        !efforts.isEmpty()
        efforts.size() == expected.size()
        efforts == expected
    }
}
