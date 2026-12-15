package org.libprunus.json

import spock.lang.Specification

class JsonTypeSpec extends Specification {

    private static final Map<JsonType, String> PUBLIC_SPELLINGS = [
        (JsonType.OBJECT): 'object',
        (JsonType.ARRAY): 'array',
        (JsonType.STRING): 'string',
        (JsonType.NUMBER): 'number',
        (JsonType.BOOLEAN): 'boolean',
        (JsonType.NULL): 'null'
    ].asImmutable()

    def "JsonType declares exactly the six types in public declaration order"() {
        given:
        def expectedTypes = PUBLIC_SPELLINGS.keySet().toList()

        when:
        def declaredTypes = JsonType.values().toList()

        then:
        declaredTypes.size() == expectedTypes.size() && !declaredTypes.isEmpty()
        declaredTypes.equals(expectedTypes)
    }

    def "the public spelling of #jsonType is #expectedSpelling"() {
        given:
        JsonType type = jsonType

        when:
        def spelling = type.spelling()

        then:
        spelling == expectedSpelling

        where:
        jsonType         | expectedSpelling
        JsonType.OBJECT  | 'object'
        JsonType.ARRAY   | 'array'
        JsonType.STRING  | 'string'
        JsonType.NUMBER  | 'number'
        JsonType.BOOLEAN | 'boolean'
        JsonType.NULL    | 'null'
    }
}
