package org.libprunus.json

import static org.libprunus.json.fixture.JsonCharacterFaults.escapeOf
import static org.libprunus.json.fixture.JsonReaderFixture.drain
import static org.libprunus.json.fixture.JsonReaderFixture.observe
import static org.libprunus.json.fixture.JsonReaderFixture.open
import static org.libprunus.json.fixture.JsonReaderFixture.rejection
import static org.libprunus.json.fixture.JsonReaderFixture.tokensOf

import spock.lang.Specification

class JsonCursorSpec extends Specification {

    private static final String DOCUMENT = '{"a":[1,{"b":null}],"c":"x"}'
    private static final JsonReadResult ACCEPTED = new JsonReadResult.Accepted()
    private static final String BYTE_ORDER_MARK = Character.toString(0xFEFF)

    def "advancing through a nested document reports each token, text and original position"() {
        given:
        def reader = open(DOCUMENT)

        when:
        def seen = drain(reader.cursor())

        then:
        verifyAll {
            tokensOf(seen) == [
                JsonToken.START_OBJECT, JsonToken.MEMBER_NAME, JsonToken.START_ARRAY, JsonToken.NUMBER,
                JsonToken.START_OBJECT, JsonToken.MEMBER_NAME, JsonToken.NULL, JsonToken.END_OBJECT,
                JsonToken.END_ARRAY, JsonToken.MEMBER_NAME, JsonToken.STRING, JsonToken.END_OBJECT
            ]
            seen*.column == [1L, 2L, 6L, 7L, 9L, 10L, 14L, 18L, 19L, 21L, 25L, 28L]
            seen*.text == [null, 'a', null, '1', null, 'b', null, null, null, 'c', 'x', null]
            reader.finish() == ACCEPTED
        }
    }

    def "advancing past the end of the root returns false each time and leaves the last token in place"() {
        given:
        def cursor = open('[]').cursor()
        drain(cursor)

        when:
        def again = cursor.next()
        def andAgain = cursor.next()

        then:
        verifyAll {
            !again
            !andAgain
            cursor.token() == JsonToken.END_ARRAY
        }
    }

    def "the token kind of a root #scenario is the matching scalar token"() {
        given:
        def cursor = open(text).cursor()

        when:
        def advanced = cursor.next()

        then:
        verifyAll {
            advanced
            cursor.token() == expected
            !cursor.next()
        }

        where:
        scenario | text    | expected
        'true'   | 'true'  | JsonToken.TRUE
        'false'  | 'false' | JsonToken.FALSE
        'null'   | 'null'  | JsonToken.NULL
        'string' | '"s"'   | JsonToken.STRING
        'number' | '7'     | JsonToken.NUMBER
    }

    def "the text of the string #scenario is the decoded content"() {
        given:
        def cursor = open('["' + literal + '"]').cursor()
        cursor.next()
        cursor.next()

        when:
        def text = cursor.text()

        then:
        verifyAll {
            cursor.token() == JsonToken.STRING
            text == expected
        }

        where:
        scenario                      | literal                                          || expected
        'with short escapes'          | 'a\\nb\\t\\"\\\\\\/'                              || 'a\nb\t"\\/'
        'with a unicode escape'       | 'x' + escapeOf(0x41) + 'y'                       || 'xAy'
        'with an escaped pair'        | escapeOf(0xD83D) + escapeOf(0xDE00)              || '😀'
        'with a raw supplementary'    | '😀'                                             || '😀'
        'with a raw byte order mark'  | BYTE_ORDER_MARK                                  || BYTE_ORDER_MARK
        'with an escaped order mark'  | escapeOf(0xFEFF)                                 || BYTE_ORDER_MARK
        'with an escaped NUL'         | escapeOf(0)                                      || '\u0000'
        'empty'                       | ''                                               || ''
    }

    def "the text of the number #literal keeps its original spelling"() {
        given:
        def cursor = open('[' + literal + ']').cursor()
        cursor.next()
        cursor.next()

        when:
        def text = cursor.text()

        then:
        verifyAll {
            cursor.token() == JsonToken.NUMBER
            text == literal
        }

        where:
        literal << ['0', '-0', '1.0', '1e0', '1E+30', '0.5e-7', '-12345678901234567890', '1e9999999999']
    }

    def "the position of a token after a line break and a supplementary character counts lines and code points"() {
        given:
        def cursor = open('[\r\n"😀",\r\n  7]').cursor()

        when:
        def seen = drain(cursor)

        then:
        seen*.line == [1L, 2L, 3L, 3L]
        seen*.column == [1L, 1L, 3L, 4L]
    }

    def "skipping an array ends on its closer and the next token is the following member name"() {
        given:
        def reader = open(DOCUMENT)
        def cursor = reader.cursor()
        cursor.next()
        cursor.next()
        cursor.next()

        when:
        def skipped = cursor.skipValue()
        def closer = observe(cursor)
        cursor.next()
        def following = observe(cursor)

        then:
        verifyAll {
            skipped
            closer.token == JsonToken.END_ARRAY
            closer.column == 19L
            following.token == JsonToken.MEMBER_NAME
            following.text == 'c'
            following.column == 21L
        }
    }

    def "skipping a scalar succeeds and leaves the cursor on that scalar"() {
        given:
        def cursor = open('[1,2]').cursor()
        cursor.next()
        cursor.next()

        when:
        def skipped = cursor.skipValue()

        then:
        verifyAll {
            skipped
            cursor.token() == JsonToken.NUMBER
            cursor.text() == '1'
            cursor.next()
            cursor.text() == '2'
        }
    }

    def "skipping the whole root object ends on its closer and the document is accepted"() {
        given:
        def reader = open(DOCUMENT)
        def cursor = reader.cursor()
        cursor.next()

        when:
        def skipped = cursor.skipValue()
        def hasMore = cursor.next()

        then:
        verifyAll {
            skipped
            cursor.token() == JsonToken.END_OBJECT
            !hasMore
            reader.finish() == ACCEPTED
        }
    }

    def "skipping a subtree with #scenario returns false, stops the cursor and reports the original first error"() {
        given:
        def reader = open(text)
        def cursor = reader.cursor()
        3.times { cursor.next() }

        when:
        def skipped = cursor.skipValue()
        def advanced = cursor.next()
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            !skipped
            !advanced
            rejected.kind() == kind
            rejected.position() == new LineColumn(1L, column)
        }

        where:
        scenario                | text                                                       | kind                           | column
        'a syntax error'        | '{"a":[1,,2],"b":1}'                                       | JsonFailure.JSON_SYNTAX        | 9L
        'a repeated name'       | '{"x":{"a":1,"a":2}}'                                      | JsonFailure.DUPLICATE_MEMBER   | 13L
        'an escaped surrogate'  | '{"x":["' + escapeOf(0xD800) + '"]}'                       | JsonFailure.UNPAIRED_SURROGATE | 8L
        'an escaped noncharacter' | '{"x":["' + escapeOf(0xFFFF) + '"]}'                     | JsonFailure.NONCHARACTER       | 8L
    }

    def "skipping a container beyond the depth bound returns false and refuses at the first refused opener"() {
        given:
        def reader = open('[[[]]]', new JsonLimits(64L, 2))
        def cursor = reader.cursor()
        cursor.next()

        when:
        def skipped = cursor.skipValue()
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            !skipped
            rejected.kind() == JsonFailure.NESTING_DEPTH
            rejected.position() == new LineColumn(1L, 3L)
        }
    }

    def "retaining an array returns a range, ends on its closer and lets the cursor continue after it"() {
        given:
        def reader = open(DOCUMENT)
        def cursor = reader.cursor()
        cursor.next()
        cursor.next()
        cursor.next()

        when:
        def range = cursor.retainValue()
        def closer = observe(cursor)
        cursor.next()
        def following = observe(cursor)

        then:
        verifyAll {
            range != null
            closer.token == JsonToken.END_ARRAY
            following.token == JsonToken.MEMBER_NAME
            following.text == 'c'
            reader.finish() == ACCEPTED
        }
    }

    def "retaining a subtree with a later syntax error returns null, stops the cursor and reports the error"() {
        given:
        def reader = open('{"a":[1,,2],"b":1}')
        def cursor = reader.cursor()
        cursor.next()
        cursor.next()
        cursor.next()

        when:
        def range = cursor.retainValue()
        def advanced = cursor.next()
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            range == null
            !advanced
            rejected.kind() == JsonFailure.JSON_SYNTAX
            rejected.position() == new LineColumn(1L, 9L)
        }
    }
}
