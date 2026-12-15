package org.libprunus.document.template.syntax

import static org.libprunus.document.template.fixture.Positions.at

import spock.lang.Specification

class TemplateCursorSpec extends Specification {

    def "at gives line one and the offset plus one as the column on a text without a line break"() {
        expect:
        new TemplateCursor(text).at(offset) == at(1, column)

        where:
        text      | offset || column
        ''        | 0      || 1
        'abc'     | 0      || 1
        'abc'     | 2      || 3
        'abc'     | 3      || 4
    }

    def "at counts each of line feed, carriage return and carriage return plus line feed as one line break"() {
        expect:
        new TemplateCursor(text).at(offset) == at(line, column)

        where:
        text           | offset || line | column
        'ab\ncd'       | 3      || 2    | 1
        'ab\ncd'       | 4      || 2    | 2
        'ab\rcd'       | 3      || 2    | 1
        'ab\rcd'       | 4      || 2    | 2
        'ab\r\ncd'     | 4      || 2    | 1
        'ab\r\ncd'     | 5      || 2    | 2
        'a\n\rb'       | 3      || 3    | 1
        'a\n\nb'       | 3      || 3    | 1
        'a\r\r\nb'     | 4      || 3    | 1
        'ab\n'         | 3      || 2    | 1
        'ab\r\n'       | 4      || 2    | 1
    }

    def "at counts the columns in UTF-16 chars so a surrogate pair takes two"() {
        expect:
        new TemplateCursor(text).at(offset) == at(line, column)

        where:
        text           | offset || line | column
        'a😀b'         | 3      || 1    | 4
        'é😀😀b'       | 5      || 1    | 6
        'x\n😀b'       | 4      || 2    | 3
    }

    def "at follows successive ascending offsets across every kind of break, and the same offset again gives the same position"() {
        given:
        def cursor = new TemplateCursor('one\ntwo\r\nthree\rfour')

        when:
        def positions = [0, 2, 4, 6, 6, 9, 13, 15, 18].collect { cursor.at(it) }

        then:
        positions == [at(1, 1), at(1, 3), at(2, 1), at(2, 3), at(2, 3), at(3, 1), at(3, 5), at(4, 1), at(4, 4)]
    }
}
