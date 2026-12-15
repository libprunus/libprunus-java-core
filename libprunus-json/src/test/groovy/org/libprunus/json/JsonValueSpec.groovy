package org.libprunus.json

import static org.libprunus.json.fixture.JsonTreeFixture.variants

import spock.lang.Specification

class JsonValueSpec extends Specification {

    def "the sealed JsonValue interface permits exactly the six tree variants"() {
        given:
        def values = variants()
        def expectedTypes = values.collect { value -> value.getClass() }.toSet()

        when:
        def permittedTypes = JsonValue.class.getPermittedSubclasses()?.toList()?.toSet()

        then:
        !values.isEmpty()
        values.size() == 6
        permittedTypes?.size() == values.size()
        permittedTypes == expectedTypes
    }
}
