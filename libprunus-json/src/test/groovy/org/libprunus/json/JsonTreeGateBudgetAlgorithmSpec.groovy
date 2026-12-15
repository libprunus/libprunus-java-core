package org.libprunus.json

import static org.libprunus.json.fixture.JsonTreeFixture.CONTROL_CHARACTER
import static org.libprunus.json.fixture.JsonTreeFixture.controlTree
import static org.libprunus.json.fixture.JsonTreeGateFixture.arrayOf
import static org.libprunus.json.fixture.JsonTreeGateFixture.limits
import static org.libprunus.json.fixture.JsonTreeGateFixture.nestedArrays
import static org.libprunus.json.fixture.JsonTreeGateFixture.number
import static org.libprunus.json.fixture.JsonTreeGateFixture.objectOf
import static org.libprunus.json.fixture.JsonTreeGateFixture.repeated
import static org.libprunus.json.fixture.JsonTreeGateFixture.sharedPairs
import static org.libprunus.json.fixture.JsonTreeGateFixture.text
import static org.libprunus.json.fixture.JsonTreeGateFixture.zeros
import static org.libprunus.json.fixture.JsonWritingFixture.codePoint

import spock.lang.Specification
import spock.lang.Timeout

class JsonTreeGateBudgetAlgorithmSpec extends Specification {

    static final long BUDGET = 1_000L
    static final int CONTROL_TAIL_LENGTH = 64
    static final int CONTROL_PREFIX_OVERHEAD = 87
    static final int LONG_KEY_UNIT = 50
    static final int LONG_KEY_SUFFIX = 20
    static final int DEEP_CHAIN_DEPTH = 200_000
    static final int SHARED_LEVELS = 40
    static final int SHARED_BOUND = 100_000
    static final int LONE_HIGH_SURROGATE = 0xD83D
    private static final int ARRAY_STRING_FRAMING_WIDTH = 4
    private static final int OBJECT_NULL_MEMBER_FRAMING_WIDTH = 9
    private static final int LARGE_TREE_WATCHDOG_SECONDS = 60

    def "check accepts a control string whose escape ends exactly at the bound and rejects one more code point at the root"() {
        given:
        def exactTree = controlTree(BUDGET - CONTROL_PREFIX_OVERHEAD, repeated('b', CONTROL_TAIL_LENGTH), [])
        def plusOneTree = controlTree(BUDGET - CONTROL_PREFIX_OVERHEAD + 1, repeated('b', CONTROL_TAIL_LENGTH), [])

        when:
        def exact = JsonTreeGate.check(exactTree, limits(BUDGET), [])
        def plusOne = JsonTreeGate.check(plusOneTree, limits(BUDGET), [])

        then:
        verifyAll {
            exact instanceof JsonTreeResult.Accepted
            !(exact instanceof JsonTreeResult.Rejected)
            plusOne instanceof JsonTreeResult.Rejected
            !(plusOne instanceof JsonTreeResult.Accepted)
            plusOne.kind() == JsonTreeResult.Kind.TEXT_LENGTH
            plusOne.position().slots().isEmpty()
        }
    }

    def "check stops inside the string at the escape that no longer fits and reports nothing found beyond it for #scenario"() {
        given:
        def tree = controlTree(BUDGET - 10, tail, extraMembers)

        when:
        def result = JsonTreeGate.check(tree, limits(BUDGET), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            !(result instanceof JsonTreeResult.Accepted)
            result.kind() == JsonTreeResult.Kind.TEXT_LENGTH
            result.position().slots().isEmpty()
        }

        where:
        scenario                                  | tail                                                                    | extraMembers
        'a clean tail and member'                 | repeated('b', CONTROL_TAIL_LENGTH)                                      | []
        'a lone surrogate at the end of the tail' | repeated('b', CONTROL_TAIL_LENGTH - 1) + codePoint(LONE_HIGH_SURROGATE) | []
        'a lone surrogate in a later sibling'     | repeated('b', CONTROL_TAIL_LENGTH)                                      | [new JsonMember('z', text(codePoint(LONE_HIGH_SURROGATE)))]
        'a later duplicate member name'           | repeated('b', CONTROL_TAIL_LENGTH)                                      | [new JsonMember('x', number('1'))]
        'a later depth refusal'                   | repeated('b', CONTROL_TAIL_LENGTH)                                      | [new JsonMember('z', nestedArrays(257))]
    }

    def "check reports a character fault that precedes the control character before any later length refusal"() {
        given:
        def tree = controlTree(BUDGET - 10, repeated('b', CONTROL_TAIL_LENGTH), [])
        def faultyContent = repeated('a', 100) + codePoint(LONE_HIGH_SURROGATE) + repeated('a', 100) + CONTROL_CHARACTER
        def faultyTree = objectOf('x', text(faultyContent + repeated('b', 900)), 'y', JsonBoolean.TRUE)

        when:
        def lengthOnly = JsonTreeGate.check(tree, limits(BUDGET), [])
        def result = JsonTreeGate.check(faultyTree, limits(BUDGET), [])

        then:
        verifyAll {
            lengthOnly.kind() == JsonTreeResult.Kind.TEXT_LENGTH
            result instanceof JsonTreeResult.Rejected
            result.kind() == JsonTreeResult.Kind.UNPAIRED_SURROGATE
            result.position().slots() == [0]
        }
    }

    def "check accepts a long key object at the exact bound and refuses one code point earlier at the root"() {
        given:
        def firstKey = repeated('a', LONG_KEY_UNIT)
        def secondKey = firstKey + repeated('b', LONG_KEY_SUFFIX)
        def tree = objectOf(firstKey, JsonNull.NULL, secondKey, number('0'))
        def exactLength = 2 * LONG_KEY_UNIT + LONG_KEY_SUFFIX + 14

        when:
        def exact = JsonTreeGate.check(tree, limits(exactLength), [])
        def oneShort = JsonTreeGate.check(tree, limits(exactLength - 1), [])

        then:
        verifyAll {
            exact instanceof JsonTreeResult.Accepted
            !(exact instanceof JsonTreeResult.Rejected)
            oneShort instanceof JsonTreeResult.Rejected
            oneShort.kind() == JsonTreeResult.Kind.TEXT_LENGTH
            oneShort.position().slots().isEmpty()
        }
    }

    def "check stops a long key at budget #remainingBudget for #scenario and never compares the unfinished key"() {
        given:
        def firstKey = repeated('a', LONG_KEY_UNIT)
        def secondKey = firstKey + secondKeySuffix
        def tree = objectOf(firstKey, JsonNull.NULL, secondKey, number('0'))

        when:
        def result = JsonTreeGate.check(tree, limits(remainingBudget), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            !(result instanceof JsonTreeResult.Accepted)
            result.kind() == expectedKind
            result.position().slots() == expectedSlots
        }

        where:
        scenario                                                   | secondKeySuffix                      | remainingBudget                        | expectedKind                    | expectedSlots
        'a prefix equal to the first key'                          | repeated('b', LONG_KEY_SUFFIX)       | 2 * LONG_KEY_UNIT + 10                 | JsonTreeResult.Kind.TEXT_LENGTH         | []
        'the closing quote of a distinct long key'                 | repeated('b', LONG_KEY_SUFFIX)       | 2 * LONG_KEY_UNIT + LONG_KEY_SUFFIX + 10 | JsonTreeResult.Kind.TEXT_LENGTH         | []
        'the colon after a complete distinct key'                  | repeated('b', LONG_KEY_SUFFIX)       | 2 * LONG_KEY_UNIT + LONG_KEY_SUFFIX + 11 | JsonTreeResult.Kind.TEXT_LENGTH         | []
        'the closing quote of an identical key'                    | ''                                   | 2 * LONG_KEY_UNIT + 10                 | JsonTreeResult.Kind.TEXT_LENGTH         | []
        'an identical key that is complete before its colon fits'  | ''                                   | 2 * LONG_KEY_UNIT + 11                 | JsonTreeResult.Kind.DUPLICATE_MEMBER    | [1]
    }

    def "check accepts and refuses the written width of #scenario as a value and as a member name"() {
        given:
        def prefix = 'a'
        def content = prefix + codePoint(writtenCodePoint)
        def valueTree = arrayOf(text(content))
        def keyTree = objectOf(content, JsonNull.NULL)
        def valueLength = ARRAY_STRING_FRAMING_WIDTH + prefix.length() + width
        def keyLength = OBJECT_NULL_MEMBER_FRAMING_WIDTH + prefix.length() + width

        when:
        def valueExact = JsonTreeGate.check(valueTree, limits(valueLength), [])
        def valueShort = JsonTreeGate.check(valueTree, limits(valueLength - 1), [])
        def keyExact = JsonTreeGate.check(keyTree, limits(keyLength), [])
        def keyShort = JsonTreeGate.check(keyTree, limits(keyLength - 1), [])

        then:
        verifyAll {
            valueExact instanceof JsonTreeResult.Accepted
            valueShort instanceof JsonTreeResult.Rejected
            valueShort.kind() == JsonTreeResult.Kind.TEXT_LENGTH
            valueShort.position().slots().isEmpty()
            keyExact instanceof JsonTreeResult.Accepted
            keyShort instanceof JsonTreeResult.Rejected
            keyShort.kind() == JsonTreeResult.Kind.TEXT_LENGTH
            keyShort.position().slots().isEmpty()
        }

        where:
        scenario                         | writtenCodePoint | width
        'a quotation mark'               | 0x22             | 2
        'a backslash'                    | 0x5C             | 2
        'a backspace'                    | 0x08             | 2
        'a form feed'                    | 0x0C             | 2
        'a line feed'                    | 0x0A             | 2
        'a carriage return'              | 0x0D             | 2
        'a tab'                          | 0x09             | 2
        'a NUL'                          | 0x00             | 6
        'a start of heading'             | 0x01             | 6
        'a vertical tab'                 | 0x0B             | 6
        'an escape control'              | 0x1B             | 6
        'a unit separator'               | 0x1F             | 6
        'a space'                        | 0x20             | 1
        'a solidus'                      | 0x2F             | 1
        'a delete control'               | 0x7F             | 1
        'a line separator'               | 0x2028           | 1
        'a byte order mark'              | 0xFEFF           | 1
        'an accented letter'                 | 0xE9             | 1
        'a replacement character'        | 0xFFFD           | 1
        'a private use character'        | 0xE000           | 1
        'a character after the noncharacter range' | 0xFDF0           | 1
        'a supplementary emoji'          | 0x1F600          | 1
        'the last supplementary private use character'  | 0x10FFFD         | 1
    }

    def "check accepts a string holding exactly the maximum written budget without overflow and refuses one more"() {
        given:
        def limit = JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS
        def exactTree = arrayOf(text(repeated('a', (int) limit - 4)))
        def plusOneTree = arrayOf(text(repeated('a', (int) limit - 3)))

        when:
        def exact = JsonTreeGate.check(exactTree, limits(limit), [])
        def plusOne = JsonTreeGate.check(plusOneTree, limits(limit), [])

        then:
        verifyAll {
            exact instanceof JsonTreeResult.Accepted
            plusOne instanceof JsonTreeResult.Rejected
            plusOne.kind() == JsonTreeResult.Kind.TEXT_LENGTH
            plusOne.position().slots().isEmpty()
        }
    }

    @Timeout(LARGE_TREE_WATCHDOG_SECONDS)
    def "check walks a chain nested far past a recursive stack with an explicit stack and stops at the depth bound"() {
        given:
        def withinBound = nestedArrays(DEEP_CHAIN_DEPTH)
        def pastBound = arrayOf(withinBound)
        def depthLimits = limits(JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS, DEEP_CHAIN_DEPTH)

        when:
        def accepted = JsonTreeGate.check(withinBound, depthLimits, [])
        def rejected = JsonTreeGate.check(pastBound, depthLimits, [])

        then:
        verifyAll {
            accepted instanceof JsonTreeResult.Accepted
            rejected instanceof JsonTreeResult.Rejected
            rejected.kind() == JsonTreeResult.Kind.NESTING_DEPTH
            rejected.position().slots().size() == DEEP_CHAIN_DEPTH
            rejected.position().slots().every { it == 0 }
        }
    }

    @Timeout(LARGE_TREE_WATCHDOG_SECONDS)
    def "check refuses a large doubly shared chain at the root when its written size exceeds the bound"() {
        given:
        def sharedGraph = sharedPairs(SHARED_LEVELS, number('1'))

        when:
        def result = JsonTreeGate.check(sharedGraph, limits(SHARED_BOUND), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            result.kind() == JsonTreeResult.Kind.TEXT_LENGTH
            result.position().slots().isEmpty()
        }
    }

    @Timeout(LARGE_TREE_WATCHDOG_SECONDS)
    def "check counts a shared pair graph of #levels levels exactly as written size #writtenLength"() {
        given:
        def sharedGraph = sharedPairs(levels, number('1'))

        when:
        def exact = JsonTreeGate.check(sharedGraph, limits(writtenLength, levels), [])
        def oneShort = JsonTreeGate.check(sharedGraph, limits(writtenLength - 1, levels), [])
        def oneShallow = JsonTreeGate.check(sharedGraph, limits(writtenLength, levels - 1), [])

        then:
        verifyAll {
            exact instanceof JsonTreeResult.Accepted
            oneShort instanceof JsonTreeResult.Rejected
            oneShort.kind() == JsonTreeResult.Kind.TEXT_LENGTH
            oneShort.position().slots().isEmpty()
            oneShallow instanceof JsonTreeResult.Rejected
            oneShallow.kind() == JsonTreeResult.Kind.NESTING_DEPTH
            oneShallow.position().slots() == zeros(levels - 1)
        }

        where:
        levels | writtenLength
        3      | 29
        10     | 4093
    }

    def "check refuses a budget of #budget at the fragment that no longer fits for #scenario and reports no slot"() {
        when:
        def result = JsonTreeGate.check(tree, limits(budget), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            result.kind() == JsonTreeResult.Kind.TEXT_LENGTH
            result.position().slots().isEmpty()
        }

        where:
        scenario                                         | tree                                                                    | budget
        'a comma between two elements'                   | arrayOf(number('1'), number('2'))                                       | 2L
        'an opening bracket of a nested container'       | arrayOf(arrayOf())                                                      | 1L
        'an opening quote of a string value'             | arrayOf(text('a'))                                                      | 1L
        'an opening quote of a member name'              | objectOf('a', number('1'))                                              | 1L
        'a colon after a member name'                    | objectOf('a', number('1'))                                              | 4L
        'a closing bracket'                              | arrayOf(number('1'))                                                    | 2L
        'a lone surrogate that does not fit the budget'  | arrayOf(text('a' + codePoint(LONE_HIGH_SURROGATE)))                  | 3L
        'a noncharacter that does not fit the budget'    | arrayOf(text('a' + codePoint(0xFFFF)))                               | 3L
        'an escape of width two that does not fit'       | arrayOf(text('\n'))                                                     | 3L
        'an escape of width six that does not fit'       | arrayOf(text(CONTROL_CHARACTER))                                         | 7L
    }

    def "check reports the text length of an opener that does not fit before the depth refusal of the same opener"() {
        when:
        def result = JsonTreeGate.check(nestedArrays(3), limits(2L, 2), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            result.kind() == JsonTreeResult.Kind.TEXT_LENGTH
            result.position().slots().isEmpty()
        }
    }

    def "a tree check that refuses leaves its duplicate work set with no open object and no held name"() {
        given:
        def tree = objectOf('a', number('1'), 'child', objectOf('b', number('2'), 'b', number('3')))
        def check = new TreeCheck(limits(BUDGET), [], JsonIJsonProof.Rule.BINARY64_V1)

        when:
        def result = check.walk(tree)

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            result.kind() == JsonTreeResult.Kind.DUPLICATE_MEMBER
            check.@duplicateNames.@activeDepth == 0
            check.@duplicateNames.@reusable.every { it.@names.isEmpty() }
        }
    }
}
