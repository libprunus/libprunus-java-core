package org.libprunus.json

import spock.lang.Specification

class JsonNullSpec extends Specification {

    def "JsonNull declares exactly the NULL constant"() {
        given:
        def expectedNames = ['NULL']

        when:
        def declaredNames = JsonNull.values()*.name()

        then:
        declaredNames.size() == expectedNames.size() && !declaredNames.isEmpty()
        declaredNames.equals(expectedNames)
    }
}
