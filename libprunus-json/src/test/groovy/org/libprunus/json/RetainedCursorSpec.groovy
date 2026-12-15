package org.libprunus.json

import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class RetainedCursorSpec extends Specification {

    private static final LineColumn ORIGIN = new LineColumn(1L, 1L)
    private static final JsonLimits ROOMY = new JsonLimits(100L, 8)

    private static RetainedRange sealed(List rows) {
        def tokens = new RetainedTokens(ROOMY, Bytes.copyOf(new byte[0]))
        rows.each { tokens.append(it[0], it[1], ORIGIN, -1L, -1L) }
        tokens.seal()
    }

    def "reading before the first next is refused for token, text, position, skipValue and retainValue"() {
        given:
        def cursor = new RetainedCursor(sealed([[JsonToken.STRING, 'a']]))

        when:
        cursor."$read"()

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'cursor has no current token'

        where:
        read << ['token', 'text', 'position', 'skipValue', 'retainValue']
    }

    def "next walks every row of a container once and then stays exhausted"() {
        given:
        def cursor = new RetainedCursor(sealed([
            [JsonToken.START_ARRAY, null], [JsonToken.NUMBER, '1'], [JsonToken.END_ARRAY, null]]))

        when:
        def seen = []
        while (cursor.next()) {
            seen << cursor.token()
        }

        then:
        verifyAll {
            seen == [JsonToken.START_ARRAY, JsonToken.NUMBER, JsonToken.END_ARRAY]
            !cursor.next()
            cursor.token() == JsonToken.END_ARRAY
        }
    }

    def "text and position read the current row"() {
        given:
        def cursor = new RetainedCursor(sealed([[JsonToken.STRING, 'a']]))
        cursor.next()

        expect:
        verifyAll {
            cursor.text() == 'a'
            cursor.position() == ORIGIN
        }
    }

    def "skipValue on a container jumps to its end and on a scalar stays put"() {
        given:
        def cursor = new RetainedCursor(sealed(rows))
        cursor.next()

        when:
        def result = cursor.skipValue()

        then:
        verifyAll {
            result
            cursor.token() == endToken
            !cursor.next()
        }

        where:
        rows                                                                                              || endToken
        [[JsonToken.START_ARRAY, null], [JsonToken.NULL, null], [JsonToken.END_ARRAY, null]]               || JsonToken.END_ARRAY
        [[JsonToken.START_OBJECT, null], [JsonToken.END_OBJECT, null]]                                     || JsonToken.END_OBJECT
        [[JsonToken.TRUE, null]]                                                                           || JsonToken.TRUE
    }

    def "skipValue on a member name is refused"() {
        given:
        def cursor = new RetainedCursor(sealed([
            [JsonToken.START_OBJECT, null], [JsonToken.MEMBER_NAME, 'k'], [JsonToken.NULL, null], [JsonToken.END_OBJECT, null]]))
        cursor.next()
        cursor.next()

        when:
        cursor.skipValue()

        then:
        thrown(IllegalStateException)
        cursor.token() == JsonToken.MEMBER_NAME
    }

    def "retainValue on a nested container yields a range that replays just that value"() {
        given:
        def cursor = new RetainedCursor(sealed([
            [JsonToken.START_ARRAY, null], [JsonToken.START_ARRAY, null], [JsonToken.NUMBER, '1'], [JsonToken.END_ARRAY, null],
            [JsonToken.NULL, null], [JsonToken.END_ARRAY, null]]))
        cursor.next()
        cursor.next()

        when:
        def range = cursor.retainValue()
        def tokenAfterRetain = cursor.token()
        def inner = new RetainedCursor(range)
        def seen = []
        while (inner.next()) {
            seen << inner.token()
        }
        def advanced = cursor.next()
        def tokenAfterAdvance = cursor.token()

        then:
        verifyAll {
            seen == [JsonToken.START_ARRAY, JsonToken.NUMBER, JsonToken.END_ARRAY]
            tokenAfterRetain == JsonToken.END_ARRAY
            advanced
            tokenAfterAdvance == JsonToken.NULL
        }
    }
}
