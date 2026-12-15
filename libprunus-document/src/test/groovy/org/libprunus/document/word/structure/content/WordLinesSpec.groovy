package org.libprunus.document.word.structure.content

import spock.lang.Specification

class WordLinesSpec extends Specification {

    def 'the first line terminator at or after the start is found whatever its kind and none gives minus one'() {
        expect:
        WordLines.terminatorFrom(text, from) == expected

        where:
        text      | from || expected
        'ab\ncd'  | 0    || 2
        'ab\rcd'  | 0    || 2
        'ab\r\ncd'| 0    || 2
        'ab\ncd'  | 3    || -1
        'ab\n\ncd'| 3    || 3
        'abcd'    | 0    || -1
        ''        | 0    || -1
    }

    def 'a carriage return followed by a line feed is one terminator and any other terminator is one character'() {
        expect:
        WordLines.past(text, terminator) == expected

        where:
        text       | terminator || expected
        'a\nb'     | 1          || 2
        'a\rb'     | 1          || 2
        'a\r\nb'   | 1          || 3
        'a\n\rb'   | 1          || 2
        'a\r'      | 1          || 2
        'a\r\r\nb' | 1          || 2
    }
}
