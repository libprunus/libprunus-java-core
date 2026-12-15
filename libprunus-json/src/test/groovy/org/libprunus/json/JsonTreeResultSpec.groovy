package org.libprunus.json

import spock.lang.Specification

class JsonTreeResultSpec extends Specification {

    def "the tree refusal kind declares exactly the six gate failures in order"() {
        when:
        def kinds = JsonTreeResult.Kind.values().toList()

        then:
        kinds == [
            JsonTreeResult.Kind.UNPAIRED_SURROGATE,
            JsonTreeResult.Kind.NONCHARACTER,
            JsonTreeResult.Kind.DUPLICATE_MEMBER,
            JsonTreeResult.Kind.TEXT_LENGTH,
            JsonTreeResult.Kind.NESTING_DEPTH,
            JsonTreeResult.Kind.NUMBER_OUT_OF_RANGE
        ]
    }
}
