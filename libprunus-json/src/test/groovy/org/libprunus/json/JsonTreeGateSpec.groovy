package org.libprunus.json

import static org.libprunus.json.fixture.JsonTreeGateFixture.DEPTH_BOUND
import static org.libprunus.json.fixture.JsonTreeGateFixture.ROOMY_LENGTH
import static org.libprunus.json.fixture.JsonTreeGateFixture.arrayOf
import static org.libprunus.json.fixture.JsonTreeGateFixture.limits
import static org.libprunus.json.fixture.JsonTreeGateFixture.nestedArrays
import static org.libprunus.json.fixture.JsonTreeGateFixture.nestedObjects
import static org.libprunus.json.fixture.JsonTreeGateFixture.number
import static org.libprunus.json.fixture.JsonTreeGateFixture.objectOf
import static org.libprunus.json.fixture.JsonTreeGateFixture.text
import static org.libprunus.json.fixture.JsonTreeGateFixture.wideObject
import static org.libprunus.json.fixture.JsonTreeGateFixture.zeros

import org.libprunus.json.fixture.JsonCharacterFaults
import spock.lang.Specification

class JsonTreeGateSpec extends Specification {

    def "check accepts #scenario and binds the proof to the checked root"() {
        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Accepted
            !(result instanceof JsonTreeResult.Rejected)
            result.proof().root().is(root)
        }

        where:
        scenario                | root
        'a string root'         | text('a')
        'a number root'         | number('-0')
        'a true root'           | JsonBoolean.TRUE
        'a false root'          | JsonBoolean.FALSE
        'a null root'           | JsonNull.NULL
        'an empty object root'  | new JsonObject([])
        'an empty array root'   | new JsonArray([])
        'a mixed nested root'   | objectOf('a', arrayOf(number('1'), text('b'), JsonNull.NULL), 'c', objectOf('d', JsonBoolean.TRUE))
    }

    def "check accepts a parent and a child that each hold their own member named a"() {
        given:
        def root = objectOf('a', number('1'), 'child', objectOf('a', number('2')), 'b', number('3'))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Accepted
            !(result instanceof JsonTreeResult.Rejected)
            result.proof().root().is(root)
        }
    }

    def "check rejects the parent's last member named a only after the child scope has closed"() {
        given:
        def root = objectOf('a', number('1'), 'child', objectOf('a', number('2')), 'a', number('3'))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            !(result instanceof JsonTreeResult.Accepted)
            result.kind() == JsonTreeResult.Kind.DUPLICATE_MEMBER
            result.position().slots() == [2]
        }
    }

    def "check accepts a child b and a parent b that are each unique in their own scope"() {
        given:
        def root = objectOf('a', number('1'), 'child', objectOf('b', number('2')), 'b', number('3'))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Accepted
            !(result instanceof JsonTreeResult.Rejected)
        }
    }

    def "check rejects the parent's second a after a child that only holds b"() {
        given:
        def root = objectOf('a', number('1'), 'child', objectOf('b', number('2')), 'a', number('3'))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            !(result instanceof JsonTreeResult.Accepted)
            result.kind() == JsonTreeResult.Kind.DUPLICATE_MEMBER
            result.position().slots() == [2]
        }
    }

    def "check rejects the second b inside the child while the parent b stays unique"() {
        given:
        def root = objectOf('a', number('1'), 'child', objectOf('b', number('2'), 'b', number('4')), 'b', number('3'))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            !(result instanceof JsonTreeResult.Accepted)
            result.kind() == JsonTreeResult.Kind.DUPLICATE_MEMBER
            result.position().slots() == [1, 1]
        }
    }

    def "check rejects the second occurrence of the name #scenario at its member index"() {
        given:
        def root = objectOf('first', number('0'), name, number('1'), 'between', number('2'), name, number('3'))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            !(result instanceof JsonTreeResult.Accepted)
            result.kind() == JsonTreeResult.Kind.DUPLICATE_MEMBER
            result.position().slots() == [3]
        }

        where:
        scenario                 | name
        'a'                      | 'a'
        'the empty name'         | ''
        'a supplementary name'   | '😀'
        'a Cyrillic name'        | 'ключ'
        'a control character'    | '\u0001'
    }

    def "check accepts an object whose names differ only by #scenario"() {
        given:
        def root = objectOf(firstName, number('1'), secondName, number('2'))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Accepted
            !(result instanceof JsonTreeResult.Rejected)
        }

        where:
        scenario                        | firstName | secondName
        'letter case'                   | 'a'       | 'A'
        'a trailing space'              | 'a'       | 'a '
        'canonical equivalent spelling' | 'é'       | 'é'
        'the empty name and a name'     | ''        | 'a'
    }

    def "check accepts the same member name in separate objects around an array"() {
        given:
        def root = objectOf('a', arrayOf(objectOf('a', number('1'))), 'b', number('2'))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Accepted
            !(result instanceof JsonTreeResult.Rejected)
        }
    }

    def "check rejects a parent duplicate after an object nested in an array has closed"() {
        given:
        def root = objectOf('a', arrayOf(objectOf('a', number('1'))), 'a', number('2'))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            !(result instanceof JsonTreeResult.Accepted)
            result.kind() == JsonTreeResult.Kind.DUPLICATE_MEMBER
            result.position().slots() == [1]
        }
    }

    def "check rejects a duplicate inside an array element at the array index and member index"() {
        given:
        def root = arrayOf(number('1'), objectOf('x', number('1'), 'x', number('2')))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            !(result instanceof JsonTreeResult.Accepted)
            result.kind() == JsonTreeResult.Kind.DUPLICATE_MEMBER
            result.position().slots() == [1, 1]
        }
    }

    def "check accepts consecutive sibling objects that share some names and each hold names of their own"() {
        given:
        def root = arrayOf(
                wideObject('shared', 20, 'first', 20),
                wideObject('shared', 20, 'second', 20),
                wideObject('shared', 20, 'third', 20),
                wideObject('shared', 5, 'fourth', 1))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Accepted
            !(result instanceof JsonTreeResult.Rejected)
        }
    }

    def "check rejects a repeated name in a narrow sibling that follows a wide sibling"() {
        given:
        def root = arrayOf(wideObject('wide', 40, 'own', 0), objectOf('a', number('1'), 'a', number('2')))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            !(result instanceof JsonTreeResult.Accepted)
            result.kind() == JsonTreeResult.Kind.DUPLICATE_MEMBER
            result.position().slots() == [1, 1]
        }
    }

    def "check accepts a name that a closed sibling object also used"() {
        given:
        def root = arrayOf(objectOf('a', number('1'), 'b', number('2')), objectOf('a', number('3')))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Accepted
            !(result instanceof JsonTreeResult.Rejected)
        }
    }

    def "check reports the first failure in member order when a duplicate precedes a depth refusal"() {
        given:
        def root = objectOf('a', number('1'), 'a', number('2'), 'deep', nestedArrays(DEPTH_BOUND + 1))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH, DEPTH_BOUND), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            !(result instanceof JsonTreeResult.Accepted)
            result.kind() == JsonTreeResult.Kind.DUPLICATE_MEMBER
            result.position().slots() == [1]
        }
    }

    def "check reports the first failure in member order when a depth refusal precedes a duplicate"() {
        given:
        def root = objectOf('deep', nestedArrays(DEPTH_BOUND + 1), 'a', number('1'), 'a', number('2'))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH, DEPTH_BOUND), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            !(result instanceof JsonTreeResult.Accepted)
            result.kind() == JsonTreeResult.Kind.NESTING_DEPTH
            result.position().slots() == [0] + zeros(DEPTH_BOUND - 1)
        }
    }

    def "check accepts the legal control and rejects #row.name in an array element at that element's slot"() {
        given:
        def legalRoot = arrayOf(text('ok'), text('before ' + row.controlProgramText + ' after'))
        def faultyRoot = arrayOf(text('ok'), text('before ' + row.programText + ' after'))

        when:
        def legal = JsonTreeGate.check(legalRoot, limits(ROOMY_LENGTH), [])
        def faulty = JsonTreeGate.check(faultyRoot, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            legal instanceof JsonTreeResult.Accepted
            !(legal instanceof JsonTreeResult.Rejected)
            faulty instanceof JsonTreeResult.Rejected
            !(faulty instanceof JsonTreeResult.Accepted)
            faulty.kind() == row.treeKind
            faulty.position().slots() == [1]
        }

        where:
        row << JsonCharacterFaults.programRows()
    }

    def "check rejects #row.name in an object member value at that member's slot"() {
        given:
        def root = objectOf('a', number('1'), 'b', text(row.programText), 'c', number('2'))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            !(result instanceof JsonTreeResult.Accepted)
            result.kind() == row.treeKind
            result.position().slots() == [1]
        }

        where:
        row << JsonCharacterFaults.programRows()
    }

    def "check accepts the legal control and rejects #row.name in a member name at that member's slot"() {
        given:
        def legalRoot = objectOf('a', number('1'), 'k' + row.controlProgramText, number('2'))
        def faultyRoot = objectOf('a', number('1'), 'k' + row.programText, number('2'))

        when:
        def legal = JsonTreeGate.check(legalRoot, limits(ROOMY_LENGTH), [])
        def faulty = JsonTreeGate.check(faultyRoot, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            legal instanceof JsonTreeResult.Accepted
            !(legal instanceof JsonTreeResult.Rejected)
            faulty instanceof JsonTreeResult.Rejected
            !(faulty instanceof JsonTreeResult.Accepted)
            faulty.kind() == row.treeKind
            faulty.position().slots() == [1]
        }

        where:
        row << JsonCharacterFaults.programRows()
    }

    def "check rejects #row.name inside nested containers at the full slot path"() {
        given:
        def root = arrayOf(number('0'), objectOf('k', arrayOf(number('1'), text(row.programText))))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            !(result instanceof JsonTreeResult.Accepted)
            result.kind() == row.treeKind
            result.position().slots() == [1, 0, 1]
        }

        where:
        row << JsonCharacterFaults.programRows()
    }

    def "check reports a faulty member name before the faulty value of the same member"() {
        given:
        def root = objectOf(
                JsonCharacterFaults.programRows().find { it.name == 'noncharacter U+FFFF' }.programText,
                text(JsonCharacterFaults.programRows().find { it.name == 'lone high surrogate' }.programText))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            result.kind() == JsonTreeResult.Kind.NONCHARACTER
            result.position().slots() == [0]
        }
    }

    def "check reports an earlier character fault before a later duplicate"() {
        given:
        def faulty = JsonCharacterFaults.programRows().first().programText
        def root = objectOf('a', text(faulty), 'b', number('1'), 'b', number('2'))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            result.kind() == JsonTreeResult.Kind.UNPAIRED_SURROGATE
            result.position().slots() == [0]
        }
    }

    def "check reports an earlier duplicate before a later character fault"() {
        given:
        def faulty = JsonCharacterFaults.programRows().first().programText
        def root = objectOf('b', number('1'), 'b', number('2'), 'a', text(faulty))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            result.kind() == JsonTreeResult.Kind.DUPLICATE_MEMBER
            result.position().slots() == [1]
        }
    }

    def "a rejection carries an immutable position snapshot"() {
        given:
        def result = JsonTreeGate.check(
                objectOf('a', number('1'), 'a', number('2')), limits(ROOMY_LENGTH), [])

        when:
        result.position().slots().add(9)

        then:
        thrown(UnsupportedOperationException)
        result.position().slots() == [1]
    }

    def "a position copies the supplied slot list at construction"() {
        given:
        def supplied = [4, 2]
        def position = new JsonTreePosition(supplied)

        when:
        supplied.set(0, 9)
        supplied.add(7)

        then:
        position.slots() == [4, 2]
    }
}
