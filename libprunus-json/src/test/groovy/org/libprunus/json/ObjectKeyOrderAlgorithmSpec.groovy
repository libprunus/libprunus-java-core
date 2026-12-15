package org.libprunus.json

import static org.libprunus.json.fixture.JsonWritingFixture.canonicalText
import static org.libprunus.json.fixture.JsonWritingFixture.codePoint
import static org.libprunus.json.fixture.JsonWritingFixture.member
import static org.libprunus.json.fixture.JsonWritingFixture.number
import static org.libprunus.json.fixture.JsonWritingFixture.object
import static org.libprunus.json.fixture.JsonWritingFixture.wideReversedObject

import spock.lang.Specification

class ObjectKeyOrderAlgorithmSpec extends Specification {

    static final int BASE_WIDTH = 1_024

    def "sort returns the members in unsigned UTF-16 key order for #scenario and leaves the object unchanged"() {
        given:
        def members = keys.collect { member(it, number('1')) }
        def object = new JsonObject(members)

        when:
        def sorted = ObjectKeyOrder.sort(object)

        then:
        verifyAll {
            sorted.length == keys.size()
            sorted.toList()*.name() == orderedKeys
            sorted.toList().every { sortedMember -> members.any { it.is(sortedMember) } }
            object.members().toList()*.name() == keys
        }

        where:
        scenario              | keys                                                          || orderedKeys
        'two keys'            | ['b', 'a']                                                    || ['a', 'b']
        'prefixes and empty'  | ['ab', 'a', '']                                               || ['', 'a', 'ab']
        'supplementary first' | [codePoint(0xE000), codePoint(0x10000), 'z']                  || ['z', codePoint(0x10000), codePoint(0xE000)]
        'mixed planes'        | [codePoint(0xFB33), codePoint(0x1F600), codePoint(0xF6), 'A'] || ['A', codePoint(0xF6), codePoint(0x1F600), codePoint(0xFB33)]
        'six keys'            | ['k3', 'k1', 'k5', 'k2', 'k4', 'k0']                          || ['k0', 'k1', 'k2', 'k3', 'k4', 'k5']
    }

    def "sort of an empty object returns no members"() {
        when:
        def sorted = ObjectKeyOrder.sort(new JsonObject([]))

        then:
        sorted.length == 0
    }

    def "sort of a singleton object returns its original member"() {
        given:
        def onlyMember = member('only', number('1'))

        when:
        def sorted = ObjectKeyOrder.sort(new JsonObject([onlyMember]))

        then:
        verifyAll {
            sorted.length == 1
            sorted[0].is(onlyMember)
        }
    }

    def "members with equal names keep their original relative order"() {
        given:
        def first = member('a', number('1'))
        def second = member('b', number('2'))
        def third = member('a', number('3'))
        def fourth = member('a', number('4'))

        when:
        def sorted = ObjectKeyOrder.sort(new JsonObject([first, second, third, fourth]))

        then:
        verifyAll {
            sorted.length == 4
            sorted[0].is(first)
            sorted[1].is(third)
            sorted[2].is(fourth)
            sorted[3].is(second)
        }
    }

    def "reversed objects of width n, n plus one and twice n sort to ascending names with one reference per key"() {
        when:
        def sorted = ObjectKeyOrder.sort(wideReversedObject(width))

        then:
        verifyAll {
            sorted.length == width
            sorted.toList()*.name() == (0..<width).collect { 'shared-prefix-' + String.format('%08d', it) }
        }

        where:
        width << [BASE_WIDTH, BASE_WIDTH + 1, 2 * BASE_WIDTH]
    }

    def "the canonical bytes of a reversed object are the keys in ascending order"() {
        given:
        def root = wideReversedObject(40)

        when:
        def written = canonicalText(root)

        then:
        written ==
                '{' + (0..<40).collect { '"shared-prefix-' + String.format('%08d', it) + '":1' }.join(',') + '}'
    }

    def "an object with one key and an object with none are written without needing an order"() {
        expect:
        canonicalText(object(member('only', number('1')))) == '{"only":1}'
        canonicalText(object()) == '{}'
    }
}
