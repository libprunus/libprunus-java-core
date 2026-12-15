package org.libprunus.json

import spock.lang.Specification

class JsonFailureSpec extends Specification {

    def "the reader refusal kind declares exactly the seven reader failures in order"() {
        when:
        def kinds = JsonFailure.values().toList()

        then:
        kinds == [
            JsonFailure.JSON_SYNTAX,
            JsonFailure.INVALID_UTF8,
            JsonFailure.UNPAIRED_SURROGATE,
            JsonFailure.NONCHARACTER,
            JsonFailure.DUPLICATE_MEMBER,
            JsonFailure.TEXT_LENGTH,
            JsonFailure.NESTING_DEPTH
        ]
    }
}
