package org.libprunus.ai.usage

import spock.lang.Specification

class UsageCheckSpec extends Specification {

    def "refuses a usage check without affected dimensions"() {
        given:

        when:
        new UsageCheck(UsageIssue.COUNT_INVALID, Set.of())

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'A usage check needs affected dimensions'
    }

    def "captures affected dimensions when the caller later changes the set"() {
        given:
        def affected = EnumSet.of(Dimension.OUTPUT)

        when:
        def check = new UsageCheck(UsageIssue.COUNT_INVALID, affected)
        affected.add(Dimension.REASONING)

        then:
        check.affected() == Set.of(Dimension.OUTPUT)
    }
}
