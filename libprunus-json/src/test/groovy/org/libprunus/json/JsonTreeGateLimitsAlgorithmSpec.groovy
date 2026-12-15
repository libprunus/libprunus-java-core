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
import static org.libprunus.json.fixture.JsonTreeGateFixture.zeros

import spock.lang.Specification

class JsonTreeGateLimitsAlgorithmSpec extends Specification {

    private static final int ROOT_SLOT_COUNT = 0

    def "check accepts a nesting of exactly #depth containers with #scenario"() {
        given:
        def root = nestedArrays(depth, innermostElement)

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH, DEPTH_BOUND), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Accepted
            !(result instanceof JsonTreeResult.Rejected)
        }

        where:
        scenario                    | depth                   | innermostElement
        'an empty innermost array'  | DEPTH_BOUND | null
        'a scalar innermost leaf'   | DEPTH_BOUND | number('0')
        'a string innermost leaf'   | DEPTH_BOUND | text('leaf')
    }

    def "check rejects an array nesting one level past the bound at the first refused container"() {
        given:
        def root = nestedArrays(DEPTH_BOUND, new JsonArray([]))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH, DEPTH_BOUND), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            !(result instanceof JsonTreeResult.Accepted)
            result.kind() == JsonTreeResult.Kind.NESTING_DEPTH
            result.position().slots() == zeros(DEPTH_BOUND)
        }
    }

    def "check accepts an object nesting of exactly the bound"() {
        when:
        def result = JsonTreeGate.check(nestedObjects(DEPTH_BOUND), limits(ROOMY_LENGTH, DEPTH_BOUND), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Accepted
            !(result instanceof JsonTreeResult.Rejected)
        }
    }

    def "check rejects an object nesting one level past the bound at the first refused member"() {
        when:
        def result = JsonTreeGate.check(nestedObjects(DEPTH_BOUND + 1), limits(ROOMY_LENGTH, DEPTH_BOUND), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            !(result instanceof JsonTreeResult.Accepted)
            result.kind() == JsonTreeResult.Kind.NESTING_DEPTH
            result.position().slots() == zeros(DEPTH_BOUND)
        }
    }

    def "check #outcome a #scenario under a depth bound of one"() {
        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH, 1), [])

        then:
        verifyAll {
            (result instanceof JsonTreeResult.Accepted) == accepted
            (result instanceof JsonTreeResult.Rejected) == !accepted
        }

        where:
        scenario                         | root                                         | accepted
        'scalar root'                    | number('0')                                  | true
        'flat array holding a scalar'    | arrayOf(number('0'))                         | true
        'flat object holding a scalar'   | objectOf('a', number('0'))                   | true
        'array holding an empty array'   | arrayOf(new JsonArray([]))                   | false
        'object holding an empty object' | objectOf('a', new JsonObject([]))            | false
        outcome = accepted ? 'accepts' : 'rejects'
    }

    def "check reports the first depth refusal at the container's own slot path inside mixed nesting"() {
        given:
        def root = arrayOf(number('1'), objectOf('a', number('2'), 'b', arrayOf(number('3'), arrayOf(number('4')))))

        when:
        def result = JsonTreeGate.check(root, limits(ROOMY_LENGTH, 3), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            !(result instanceof JsonTreeResult.Accepted)
            result.kind() == JsonTreeResult.Kind.NESTING_DEPTH
            result.position().slots() == [1, 1, 1]
        }
    }

    def "check accepts a tree of exactly #expectedLength written code points and rejects it one code point earlier at the root"() {
        when:
        def exact = JsonTreeGate.check(root, limits(expectedLength), [])
        def oneShort = JsonTreeGate.check(root, limits(expectedLength - 1), [])

        then:
        verifyAll {
            exact instanceof JsonTreeResult.Accepted
            !(exact instanceof JsonTreeResult.Rejected)
            oneShort instanceof JsonTreeResult.Rejected
            !(oneShort instanceof JsonTreeResult.Accepted)
            oneShort.kind() == JsonTreeResult.Kind.TEXT_LENGTH
            oneShort.position().slots().size() == ROOT_SLOT_COUNT
        }

        where:
        root                                                                                                           | expectedLength
        text('ab')                                                                                                     | 4
        number('123456789012345678901234567890')                                                                       | 22
        number('1e+30')                                                                                                | 5
        number('-1.5E-10')                                                                                             | 8
        JsonBoolean.TRUE                                                                                               | 4
        JsonBoolean.FALSE                                                                                              | 5
        JsonNull.NULL                                                                                                  | 4
        new JsonArray([])                                                                                              | 2
        new JsonObject([])                                                                                             | 2
        arrayOf(number('1'), number('2'))                                                                              | 5
        objectOf('a', number('1'))                                                                                     | 7
        objectOf('a', arrayOf(JsonBoolean.TRUE, JsonNull.NULL), 'b', new JsonObject([]))                               | 24
        objectOf('x', arrayOf(text('a'), number('1.5'), JsonBoolean.FALSE, JsonNull.NULL, objectOf('y', text(''))))   | 35
        objectOf('a', objectOf('b', new JsonArray([])), 'c', arrayOf(new JsonArray([])))                               | 23
        arrayOf(objectOf('k', text('v')), objectOf('k', text('w')))                                                    | 21
        arrayOf(text('😀😀'))                                                                                           | 6
    }

    def "check accepts #literal at a budget of one and the limits refuse a budget of zero"() {
        when:
        def result = JsonTreeGate.check(number(literal), limits(1), [])
        new JsonLimits(0, DEPTH_BOUND)

        then:
        thrown(IllegalArgumentException)
        result instanceof JsonTreeResult.Accepted

        where:
        literal << ['0', '-0', '1.0']
    }

    def "a #budget code point budget admits the number #literal with a shorter canonical spelling"() {
        when:
        def result = JsonTreeGate.check(number(literal), limits(budget), [])

        then:
        result instanceof JsonTreeResult.Accepted

        where:
        literal                          | budget
        '-0'                             | 2
        '1.0'                            | 2
        '1.0'                            | 3
        '123456789012345678901234567890' | 29
        '123456789012345678901234567890' | 30
    }

    def "check counts a shared subtree once per logical occurrence"() {
        given:
        def shared = arrayOf(number('1'), number('2'))
        def root = arrayOf(shared, shared, shared)

        when:
        def exact = JsonTreeGate.check(root, limits(19), [])
        def oneShort = JsonTreeGate.check(root, limits(18), [])

        then:
        verifyAll {
            exact instanceof JsonTreeResult.Accepted
            oneShort instanceof JsonTreeResult.Rejected
            oneShort.kind() == JsonTreeResult.Kind.TEXT_LENGTH
            oneShort.position().slots().isEmpty()
        }
    }
}
