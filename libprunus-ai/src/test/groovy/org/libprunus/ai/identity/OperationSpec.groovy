package org.libprunus.ai.identity

import spock.lang.Specification

class OperationSpec extends Specification {

    def "operation values contain exactly GENERATE, EMBED, and RERANK in declaration order"() {
        given:
        def expected = [Operation.GENERATE, Operation.EMBED, Operation.RERANK]

        when:
        def operations = Operation.values().toList()

        then:
        !operations.isEmpty()
        operations.size() == expected.size()
        operations == expected
    }
}
