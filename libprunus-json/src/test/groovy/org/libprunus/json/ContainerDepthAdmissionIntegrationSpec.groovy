package org.libprunus.json

import static org.libprunus.json.fixture.JsonReaderFixture.drain
import static org.libprunus.json.fixture.JsonReaderFixture.open
import static org.libprunus.json.fixture.JsonReaderFixture.rejection
import static org.libprunus.json.fixture.JsonReaderFixture.utf8Bytes
import static org.libprunus.json.fixture.JsonTreeGateFixture.ROOMY_LENGTH
import static org.libprunus.json.fixture.JsonTreeGateFixture.nestedArrays
import static org.libprunus.json.fixture.JsonTreeGateFixture.nestedObjects
import static org.libprunus.json.fixture.JsonTreeGateFixture.zeros

import org.libprunus.core.bytes.Bytes
import spock.lang.Specification
import tools.jackson.core.StreamReadConstraints

class ContainerDepthAdmissionIntegrationSpec extends Specification {

    private static final LineColumn START = new LineColumn(1L, 1L)
    private static final int OBJECT_OPENER_STRIDE = 5

    enum Shape {
        ARRAYS,
        OBJECTS

        String text(int depth) {
            this == ARRAYS ? '[' * depth + ']' * depth : '{"a":' * (depth - 1) + '{}' + '}' * (depth - 1)
        }

        long openerColumn(int depth) {
            this == ARRAYS ? depth : OBJECT_OPENER_STRIDE * (depth - 1) + 1L
        }

        int tokenCount(int depth) {
            this == ARRAYS ? 2 * depth : 3 * depth - 1
        }

        JsonValue tree(int depth) {
            this == ARRAYS ? nestedArrays(depth) : nestedObjects(depth)
        }
    }

    private static JsonLimits limitsWithDepth(int depth) {
        new JsonLimits(ROOMY_LENGTH, depth)
    }

    def "the reader admits nested #shape to exactly the maximum depth #depth and refuses one level more at that opener"() {
        given:
        def limits = limitsWithDepth(depth)
        def accepted = open(shape.text(depth), limits)
        def refused = open(shape.text(depth + 1), limits)

        when:
        def acceptedTokens = drain(accepted.cursor())
        def acceptedResult = accepted.finish()
        drain(refused.cursor())
        def refusedResult = rejection(refused.finish())

        then:
        verifyAll {
            acceptedTokens.size() == shape.tokenCount(depth)
            acceptedResult == new JsonReadResult.Accepted()
            refusedResult.kind() == JsonFailure.NESTING_DEPTH
            refusedResult.position() == new LineColumn(1L, shape.openerColumn(depth + 1))
        }

        where:
        [shape, depth] << [Shape.values().toList(), [1, 2, 5]].combinations()
    }

    def "default limits admit #shape through Jackson's default depth and an explicit increase admits one more"() {
        given:
        def depth = StreamReadConstraints.DEFAULT_MAX_DEPTH
        def defaults = new JsonLimits()
        def raised = new JsonLimits(depth + 1)
        def pastDepthInput = utf8Bytes(shape.text(depth + 1))
        def pastDepthTree = shape.tree(depth + 1)

        when:
        def readerAtDepth = open(shape.text(depth), defaults).finish()
        def readerPastDepth = JsonReader.open(pastDepthInput, defaults).finish()
        def raisedReader = JsonReader.open(pastDepthInput, raised).finish()
        def gateAtDepth = JsonTreeGate.check(shape.tree(depth), defaults, [])
        def gatePastDepth = JsonTreeGate.check(pastDepthTree, defaults, [])
        def raisedGate = JsonTreeGate.check(pastDepthTree, raised, [])

        then:
        verifyAll {
            defaults == new JsonLimits(JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS, depth)
            readerAtDepth == new JsonReadResult.Accepted()
            readerPastDepth == new JsonReadResult.Rejected(
                    JsonFailure.NESTING_DEPTH, new LineColumn(1L, shape.openerColumn(depth + 1)))
            raisedReader == new JsonReadResult.Accepted()
            gateAtDepth instanceof JsonTreeResult.Accepted
            gatePastDepth == new JsonTreeResult.Rejected(JsonTreeResult.Kind.NESTING_DEPTH, new JsonTreePosition(zeros(depth)))
            raisedGate instanceof JsonTreeResult.Accepted
        }

        where:
        shape << Shape.values()
    }

    def "the retained store admits containers to exactly the maximum depth #depth and refuses one level more"() {
        given:
        def retained = new RetainedTokens(limitsWithDepth(depth), Bytes.copyOf(new byte[0]))
        depth.times { retained.append(JsonToken.START_ARRAY, null, START, -1L, -1L) }

        when:
        retained.append(JsonToken.START_ARRAY, null, START, -1L, -1L)

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'retained container is outside the capture bounds'
            retained.@size == depth
            retained.@depth == depth
        }

        where:
        depth << [1, 2, 5]
    }

    def "the tree gate admits nested #shape to exactly the maximum depth #depth and refuses one level more at the slot path of the refused container"() {
        given:
        def limits = limitsWithDepth(depth)

        when:
        def accepted = JsonTreeGate.check(shape.tree(depth), limits, [])
        def refused = JsonTreeGate.check(shape.tree(depth + 1), limits, [])

        then:
        verifyAll {
            accepted instanceof JsonTreeResult.Accepted
            refused instanceof JsonTreeResult.Rejected
            refused.kind() == JsonTreeResult.Kind.NESTING_DEPTH
            refused.position().slots() == zeros(depth)
        }

        where:
        [shape, depth] << [Shape.values().toList(), [1, 2, 5]].combinations()
    }
}
