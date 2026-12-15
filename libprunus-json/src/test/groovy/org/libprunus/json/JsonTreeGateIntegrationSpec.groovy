package org.libprunus.json

import static org.libprunus.json.fixture.JsonTreeGateFixture.DEPTH_BOUND
import static org.libprunus.json.fixture.JsonTreeGateFixture.ROOMY_LENGTH
import static org.libprunus.json.fixture.JsonTreeGateFixture.arrayOf
import static org.libprunus.json.fixture.JsonTreeGateFixture.limits
import static org.libprunus.json.fixture.JsonTreeGateFixture.nestedArrays
import static org.libprunus.json.fixture.JsonTreeGateFixture.number
import static org.libprunus.json.fixture.JsonTreeGateFixture.objectOf
import static org.libprunus.json.fixture.JsonTreeGateFixture.readToEnd
import static org.libprunus.json.fixture.JsonTreeGateFixture.text
import static org.libprunus.json.fixture.JsonTreeGateFixture.zeros
import static org.libprunus.json.fixture.JsonWritingFixture.codePoint
import static org.libprunus.json.fixture.JsonWritingFixture.utf8

import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class JsonTreeGateIntegrationSpec extends Specification {

    static final int LONE_HIGH_SURROGATE = 0xD800
    static final int NONCHARACTER = 0xFFFF
    static final List<Map<String, Object>> REJECTED_DOCUMENTS = [
        [
            scenario        : 'a name repeated through an escape',
            jsonText        : '{"a":1,"\\u0061":2}',
            tree            : objectOf('a', number('1'), 'a', number('2')),
            limits          : limits(ROOMY_LENGTH),
            expectedReadKind: JsonFailure.DUPLICATE_MEMBER,
            expectedTreeKind: JsonTreeResult.Kind.DUPLICATE_MEMBER,
            expectedSlots   : [1]
        ],
        [
            scenario        : 'an escaped lone high surrogate',
            jsonText        : '["ok","\\uD800"]',
            tree            : arrayOf(text('ok'), text(codePoint(LONE_HIGH_SURROGATE))),
            limits          : limits(ROOMY_LENGTH),
            expectedReadKind: JsonFailure.UNPAIRED_SURROGATE,
            expectedTreeKind: JsonTreeResult.Kind.UNPAIRED_SURROGATE,
            expectedSlots   : [1]
        ],
        [
            scenario        : 'an escaped noncharacter',
            jsonText        : '{"a":"\\uFFFF"}',
            tree            : objectOf('a', text(codePoint(NONCHARACTER))),
            limits          : limits(ROOMY_LENGTH),
            expectedReadKind: JsonFailure.NONCHARACTER,
            expectedTreeKind: JsonTreeResult.Kind.NONCHARACTER,
            expectedSlots   : [0]
        ],
        [
            scenario        : 'one container past a depth bound of one',
            jsonText        : '[[]]',
            tree            : nestedArrays(2),
            limits          : limits(ROOMY_LENGTH, 1),
            expectedReadKind: JsonFailure.NESTING_DEPTH,
            expectedTreeKind: JsonTreeResult.Kind.NESTING_DEPTH,
            expectedSlots   : zeros(1)
        ],
        [
            scenario        : 'one code point past the length bound',
            jsonText        : '["ab"]',
            tree            : arrayOf(text('ab')),
            limits          : limits(5),
            expectedReadKind: JsonFailure.TEXT_LENGTH,
            expectedTreeKind: JsonTreeResult.Kind.TEXT_LENGTH,
            expectedSlots   : []
        ]
    ]

    def "the byte reader and the tree gate both accept the same document of nested members"() {
        given:
        def jsonText = '{"a":1,"child":{"a":2},"list":[{"a":3},{"a":4}],"b":3}'
        def tree = objectOf(
                'a', number('1'),
                'child', objectOf('a', number('2')),
                'list', arrayOf(objectOf('a', number('3')), objectOf('a', number('4'))),
                'b', number('3'))

        when:
        def readResult = readToEnd(jsonText, limits(ROOMY_LENGTH))
        def gateResult = JsonTreeGate.check(tree, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            readResult instanceof JsonReadResult.Accepted
            !(readResult instanceof JsonReadResult.Rejected)
            gateResult instanceof JsonTreeResult.Accepted
            !(gateResult instanceof JsonTreeResult.Rejected)
        }
    }

    def "the byte reader and the tree gate both accept a document of exactly the bound depth and length"() {
        given:
        def depth = DEPTH_BOUND
        def jsonText = '[' * depth + ']' * depth
        def tree = nestedArrays(depth)

        when:
        def readResult = readToEnd(jsonText, limits(jsonText.length(), depth))
        def gateResult = JsonTreeGate.check(tree, limits(jsonText.length(), depth), [])

        then:
        verifyAll {
            readResult instanceof JsonReadResult.Accepted
            gateResult instanceof JsonTreeResult.Accepted
        }
    }

    def "the canonical writer writes the number at the exact width admitted by the gate"() {
        given:
        def root = number('1e21')
        def canonicalSpelling = '1e+21'
        def width = canonicalSpelling.length()
        def expected = Bytes.copyOf(utf8(canonicalSpelling))

        when:
        def admitted = JsonTreeGate.check(root, limits(width), [])
        def written = JsonWriter.canonical(root, width, JsonOutput.bytes(width))
        def gateRefusal = JsonTreeGate.check(root, limits(width - 1), [])
        def writerRefusal = JsonWriter.canonical(root, width - 1, JsonOutput.bytes(width))

        then:
        verifyAll {
            admitted.proof().root().is(root)
            written == new JsonWriteResult.Written(expected)
            gateRefusal == new JsonTreeResult.Rejected(JsonTreeResult.Kind.TEXT_LENGTH, new JsonTreePosition([]))
            writerRefusal == new JsonWriteResult.Rejected(JsonWriteResult.Kind.TEXT_LENGTH)
        }
    }

    def "the byte reader and the tree gate report matching refusals for #row.scenario and the gate reports the tree slots"() {
        when:
        def readResult = readToEnd(row.jsonText, row.limits)
        def gateResult = JsonTreeGate.check(row.tree, row.limits, [])

        then:
        verifyAll {
            readResult instanceof JsonReadResult.Rejected
            !(readResult instanceof JsonReadResult.Accepted)
            readResult.kind() == row.expectedReadKind
            gateResult instanceof JsonTreeResult.Rejected
            !(gateResult instanceof JsonTreeResult.Accepted)
            gateResult.kind() == row.expectedTreeKind
            gateResult.position().slots() == row.expectedSlots
        }

        where:
        row << REJECTED_DOCUMENTS
    }

    def "the rejected documents exercise every tree refusal kind exactly once"() {
        when:
        def gateKinds = REJECTED_DOCUMENTS.collect { Map<String, Object> row ->
            JsonTreeGate.check(row.tree, row.limits, []).kind()
        }
        gateKinds << JsonTreeGate.check(number('1e999'), limits(ROOMY_LENGTH), []).kind()
        def declaredKinds = JsonTreeResult.Kind.values().toList()

        then:
        verifyAll {
            gateKinds.size() == declaredKinds.size()
            gateKinds.toSet() == declaredKinds.toSet()
        }
    }
}
