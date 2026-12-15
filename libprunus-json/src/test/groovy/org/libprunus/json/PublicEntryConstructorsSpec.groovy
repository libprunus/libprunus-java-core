package org.libprunus.json

import java.lang.reflect.Constructor
import java.lang.reflect.Modifier
import spock.lang.Specification

class PublicEntryConstructorsSpec extends Specification {

    def "#type.simpleName is final and declares at least one constructor, none of which is public, and #accessScenario"() {
        when:
        List<Constructor<?>> constructors = type.declaredConstructors.toList()

        then:
        verifyAll {
            !constructors.isEmpty()
            constructors.every { !Modifier.isProtected(it.modifiers) }
            !everyPrivate || constructors.every { Modifier.isPrivate(it.modifiers) }
            type.constructors.length == 0
            Modifier.isFinal(type.modifiers)
        }

        where:
        type             | everyPrivate | accessScenario
        JsonReader       | true         | 'every one is private'
        JsonCursor       | true         | 'every one is private'
        JsonWriter       | true         | 'every one is private'
        JsonOutput       | true         | 'every one is private'
        Sha256Sink       | true         | 'every one is private'
        JsonStringSpan   | false        | 'the constructor is package-private'
    }

    def "the table covers the six public entry types"() {
        expect:
        ENTRY_TYPES.size() == 6
        ENTRY_TYPES.every { Modifier.isPublic(it.modifiers) }
    }

    private static final List<Class<?>> ENTRY_TYPES = [JsonReader, JsonCursor, JsonWriter, JsonOutput, Sha256Sink, JsonStringSpan]
}
