package org.libprunus.json

import spock.lang.Specification

class LineColumnSpec extends Specification {

    private static final long FIRST_COORDINATE = 1L
    private static final long BEYOND_INT_RANGE = Integer.MAX_VALUE + 1L
    private static final long REFERENCE_LINE = 4L
    private static final long REFERENCE_COLUMN = 7L

    def "constructing a position preserves both coordinates at #line and #column as long values"() {
        given:
        Map<String, Long> coordinates = [line: line, column: column]

        when:
        def position = lineColumn(coordinates)

        then:
        verifyAll {
            position.line() == line
            position.column() == column
        }

        where:
        line              | column
        FIRST_COORDINATE  | FIRST_COORDINATE
        BEYOND_INT_RANGE  | Long.MAX_VALUE
    }

    def "constructing a position with #scenario throws and returns no position"() {
        when:
        new LineColumn(line, column)

        then:
        thrown(IllegalArgumentException)

        where:
        scenario               | line             | column
        'line zero'            | 0L               | FIRST_COORDINATE
        'column zero'          | FIRST_COORDINATE | 0L
        'a negative line'      | -1L              | FIRST_COORDINATE
        'a negative column'    | FIRST_COORDINATE | -1L
        'the lowest long line' | Long.MIN_VALUE   | FIRST_COORDINATE
    }

    def "position equality uses both coordinates and equal positions share a hash"() {
        given:
        def first = lineColumn(line: REFERENCE_LINE, column: REFERENCE_COLUMN)
        def second = lineColumn(line: otherLine, column: otherColumn)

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
        otherLine           | otherColumn           || expectedEqual
        REFERENCE_LINE      | REFERENCE_COLUMN      || true
        REFERENCE_LINE + 1L | REFERENCE_COLUMN      || false
        REFERENCE_LINE      | REFERENCE_COLUMN + 1L || false
    }

    private static LineColumn lineColumn(Map<String, Long> coordinates) {
        new LineColumn(coordinates.line, coordinates.column)
    }
}
