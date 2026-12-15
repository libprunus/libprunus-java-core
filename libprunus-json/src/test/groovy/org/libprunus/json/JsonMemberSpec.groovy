package org.libprunus.json

import spock.lang.Specification

class JsonMemberSpec extends Specification {

    def "a member preserves its name and value for #scenario"() {
        given:
        String name = inputName
        JsonValue value = inputValue

        when:
        def member = new JsonMember(name, value)

        then:
        verifyAll {
            member.name().equals(name)
            value.equals(member.value())
        }

        where:
        scenario             | inputName | inputValue
        'explicit JSON null' | 'flag'    | JsonNull.NULL
        'an empty name'      | ''        | JsonBoolean.FALSE
    }

    def "constructing a member with a Java-null #missingComponent throws without returning a member"() {
        given:

        when:
        new JsonMember(name, value)

        then:
        thrown(expectedException)

        where:
        missingComponent | name   | value         || expectedException
        'name'           | null   | JsonNull.NULL || NullPointerException
        'value'          | 'flag' | null          || NullPointerException
    }

    def "member equality uses both the name and the value and equal members share a hash"() {
        given:
        def first = new JsonMember('flag', JsonNull.NULL)
        def second = new JsonMember(new String(otherName.toCharArray()), otherValue)

        when:
        def forward = first.equals(second)
        def backward = second.equals(first)
        def firstHash = first.hashCode()
        def secondHash = second.hashCode()

        then:
        verifyAll {
            forward == expectedEqual
            backward == expectedEqual
            !expectedEqual || firstHash == secondHash
        }

        where:
        otherName | otherValue        || expectedEqual
        'flag'    | JsonNull.NULL     || true
        'other'   | JsonNull.NULL     || false
        'flag'    | JsonBoolean.FALSE || false
    }
}
