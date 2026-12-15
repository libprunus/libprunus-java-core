package org.libprunus.json

import static org.libprunus.json.fixture.JsonReaderFixture.open
import static org.libprunus.json.fixture.JsonReaderFixture.rejection

import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class JsonLimitsSpec extends Specification {

    private static final long MAXIMUM = JsonLimits.MAXIMUM_WRITTEN_CODE_POINTS
    private static final int SOME_DEPTH = 4
    private static final long SOME_BUDGET = 64L
    private static final int UTF8_MAXIMUM_BYTES_PER_CODE_POINT = 4
    private static final long PUBLISHED_MAXIMUM_WRITTEN_CODE_POINTS = 8_388_608L

    def "constructing limits at #scenario keeps both components"() {
        when:
        def limits = new JsonLimits(budget, depth)

        then:
        verifyAll {
            limits.maxWrittenCodePoints() == budget
            limits.maxContainerDepth() == depth
        }

        where:
        scenario                    | budget  | depth
        'the smallest budget'       | 1L      | SOME_DEPTH
        'the default budget'        | MAXIMUM | SOME_DEPTH
        'one above the default'     | MAXIMUM + 1 | SOME_DEPTH
        'depth zero'                | SOME_BUDGET | 0
        'the largest depth'         | SOME_BUDGET | Integer.MAX_VALUE
    }

    def "an explicit #scenario beyond the default retains its written and UTF-16 capacities"() {
        given:
        def utf16Units = Math.toIntExact(2L * budget)

        when:
        def limits = new JsonLimits(budget, SOME_DEPTH)

        then:
        verifyAll {
            limits.maxWrittenCodePoints() == budget
            limits.maxContainerDepth() == SOME_DEPTH
            limits.maximumUtf16Units() == utf16Units
        }

        where:
        scenario                     | budget
        'budget one past the default' | MAXIMUM + 1
        'representable maximum'       | JsonLimits.MAXIMUM_REPRESENTABLE_CODE_POINTS
    }

    def "constructing limits with #scenario throws and builds nothing"() {
        when:
        new JsonLimits(budget, depth)

        then:
        thrown(IllegalArgumentException)

        where:
        scenario                     | budget      | depth
        'a zero budget'              | 0L          | SOME_DEPTH
        'a negative budget'          | -1L         | SOME_DEPTH
        'a budget beyond UTF-16 capacity' | JsonLimits.MAXIMUM_REPRESENTABLE_CODE_POINTS + 1 | SOME_DEPTH
        'the lowest long budget'     | Long.MIN_VALUE | SOME_DEPTH
        'the highest long budget'    | Long.MAX_VALUE | SOME_DEPTH
        'depth minus one'            | SOME_BUDGET | -1
        'the lowest integer depth'   | SOME_BUDGET | Integer.MIN_VALUE
    }

    def "the written code point default is a quarter of the default byte budget and 8 Mi code points"() {
        expect:
        verifyAll {
            MAXIMUM == Bytes.MAXIMUM_SIZE / UTF8_MAXIMUM_BYTES_PER_CODE_POINT
            MAXIMUM == PUBLISHED_MAXIMUM_WRITTEN_CODE_POINTS
        }
    }

    def "a container is admitted at enclosing depth #enclosing under a maximum depth of #maximum exactly when the enclosing depth is below it"() {
        given:
        def limits = new JsonLimits(SOME_BUDGET, maximum)

        expect:
        limits.permitsContainerAtDepth(enclosing) == admitted

        where:
        maximum           | enclosing             || admitted
        0                 | 0                     || false
        1                 | 0                     || true
        1                 | 1                     || false
        3                 | 2                     || true
        3                 | 3                     || false
        3                 | 4                     || false
        Integer.MAX_VALUE | 0                     || true
        Integer.MAX_VALUE | Integer.MAX_VALUE - 1 || true
        Integer.MAX_VALUE | Integer.MAX_VALUE     || false
    }

    def "the Jackson nesting ceiling is one above the maximum depth and saturates at the largest integer"() {
        expect:
        new JsonLimits(SOME_BUDGET, maximum).jacksonNestingDepth() == ceiling

        where:
        maximum               || ceiling
        0                     || 1
        1                     || 2
        7                     || 8
        Integer.MAX_VALUE - 1 || Integer.MAX_VALUE
        Integer.MAX_VALUE     || Integer.MAX_VALUE
    }

    def "the stream constraints handed to Jackson carry the ceiling derived from the same maximum depth"() {
        given:
        def limits = new JsonLimits(SOME_BUDGET, maximum)

        expect:
        JacksonInput.constraints(limits).getMaxNestingDepth() == limits.jacksonNestingDepth()

        where:
        maximum << [0, 1, 7, Integer.MAX_VALUE]
    }

    def "the UTF-16 capacity is twice the written code point budget at its extremes"() {
        expect:
        new JsonLimits(budget, SOME_DEPTH).maximumUtf16Units() == units

        where:
        budget  || units
        1L      || 2
        SOME_BUDGET || 128
        MAXIMUM || 2 * PUBLISHED_MAXIMUM_WRITTEN_CODE_POINTS
    }

    def "with depth zero a #scenario root is read to completion"() {
        given:
        def reader = open(text, new JsonLimits(SOME_BUDGET, 0))
        def cursor = reader.cursor()

        when:
        def advanced = cursor.next()
        def token = cursor.token()
        def result = reader.finish()

        then:
        verifyAll {
            advanced
            token == expectedToken
            result == new JsonReadResult.Accepted()
        }

        where:
        scenario | text    || expectedToken
        'number' | '0'     || JsonToken.NUMBER
        'string' | '"a"'   || JsonToken.STRING
        'null'   | 'null'  || JsonToken.NULL
        'true'   | 'true'  || JsonToken.TRUE
    }

    def "with depth zero a #scenario root is refused at its opener and delivers no token"() {
        given:
        def reader = open(text, new JsonLimits(SOME_BUDGET, 0))
        def cursor = reader.cursor()

        when:
        def advanced = cursor.next()
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            !advanced
            rejected.kind() == JsonFailure.NESTING_DEPTH
            rejected.position() == new LineColumn(1L, 1L)
        }

        where:
        scenario       | text
        'empty array'  | '[]'
        'empty object' | '{}'
    }
}
