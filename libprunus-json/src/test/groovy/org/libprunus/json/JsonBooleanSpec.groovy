package org.libprunus.json

import spock.lang.Specification

class JsonBooleanSpec extends Specification {

    def "JsonBoolean declares exactly the TRUE and FALSE constants"() {
        given:
        Set<String> expectedNames = ['TRUE', 'FALSE'] as Set

        when:
        def declaredNames = JsonBoolean.values()*.name()

        then:
        declaredNames.size() == expectedNames.size() && !declaredNames.isEmpty()
        declaredNames.toSet() == expectedNames
    }
}
