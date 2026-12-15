package org.libprunus.json

import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class RetainedTokensSpec extends Specification {

    private static final LineColumn ORIGIN = new LineColumn(1L, 1L)
    private static final int INITIAL_CAPACITY = 16
    private static final Bytes NO_INPUT = Bytes.copyOf(new byte[0])

    private static RetainedTokens tokensWith(long rowLimit, int depthLimit = 8) {
        new RetainedTokens(new JsonLimits(rowLimit, depthLimit), NO_INPUT)
    }

    def "a sealed range reports every token, its text and its position"() {
        given:
        def tokens = tokensWith(10L)
        tokens.append(JsonToken.START_ARRAY, null, new LineColumn(1L, 1L), -1L, -1L)
        tokens.append(JsonToken.STRING, 'a', new LineColumn(1L, 2L), -1L, -1L)
        tokens.append(JsonToken.END_ARRAY, null, new LineColumn(1L, 5L), -1L, -1L)

        when:
        def range = tokens.seal()

        then:
        verifyAll {
            range.tokens().is(tokens)
            range.firstIndex() == 0
            (0..2).collect { tokens.token(it) } == [JsonToken.START_ARRAY, JsonToken.STRING, JsonToken.END_ARRAY]
            tokens.text(1) == 'a'
            (0..2).collect { tokens.position(it) } == [new LineColumn(1L, 1L), new LineColumn(1L, 2L), new LineColumn(1L, 5L)]
        }
    }

    def "a token whose text is the empty string is kept and the one without text refuses text"() {
        given:
        def tokens = tokensWith(10L)
        tokens.append(JsonToken.STRING, '', ORIGIN, -1L, -1L)
        tokens.append(JsonToken.NULL, null, ORIGIN, -1L, -1L)

        when:
        tokens.text(1)

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'token has no text'
            tokens.text(0) == ''
        }
    }

    def "a row beyond the appended rows or below zero is refused for token, text and position"() {
        given:
        def tokens = tokensWith(10L)
        tokens.append(JsonToken.STRING, 'a', ORIGIN, -1L, -1L)

        when:
        tokens."$read"(index)

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'cursor has no current token'

        where:
        [read, index] << [['token', 'text', 'position'], [-1, 1]].combinations()
    }

    def "the last appended row is readable"() {
        given:
        def tokens = tokensWith(10L)
        tokens.append(JsonToken.STRING, 'a', ORIGIN, -1L, -1L)
        tokens.append(JsonToken.STRING, 'b', ORIGIN, -1L, -1L)

        expect:
        tokens.text(1) == 'b'
    }

    def "end indexes of scalars are themselves and those of nested containers are their closing rows"() {
        given:
        def tokens = tokensWith(20L)
        [JsonToken.START_ARRAY, JsonToken.NULL, JsonToken.START_OBJECT, JsonToken.MEMBER_NAME, JsonToken.TRUE,
         JsonToken.END_OBJECT, JsonToken.START_ARRAY, JsonToken.END_ARRAY, JsonToken.END_ARRAY].eachWithIndex { token, index ->
            tokens.append(token, token == JsonToken.MEMBER_NAME ? 'k' : null, ORIGIN, -1L, -1L)
        }

        expect:
        (0..8).collect { tokens.endIndex(it) } == [8, 1, 5, 3, 4, 5, 7, 7, 8]
    }

    def "an append after the range is sealed is refused and stores nothing"() {
        given:
        def tokens = tokensWith(10L)
        tokens.append(JsonToken.NULL, null, ORIGIN, -1L, -1L)
        tokens.seal()

        when:
        tokens.append(JsonToken.NULL, null, ORIGIN, -1L, -1L)

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'retained token is outside the capture bounds'
            tokens.size == 1
        }
    }

    def "an append beyond the row limit is refused and the rows up to the limit are accepted"() {
        given:
        def tokens = tokensWith(2L)
        tokens.append(JsonToken.NULL, null, ORIGIN, -1L, -1L)
        tokens.append(JsonToken.NULL, null, ORIGIN, -1L, -1L)

        when:
        tokens.append(JsonToken.NULL, null, ORIGIN, -1L, -1L)

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'retained token is outside the capture bounds'
            tokens.size == 2
        }
    }

    def "text up to twice the row limit in code units is kept and one unit more is refused"() {
        given:
        def tokens = tokensWith(3L)
        tokens.append(JsonToken.STRING, 'abcd', ORIGIN, -1L, -1L)
        tokens.append(JsonToken.STRING, 'ef', ORIGIN, -1L, -1L)

        when:
        tokens.append(JsonToken.STRING, 'g', ORIGIN, -1L, -1L)

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'retained token is outside the capture bounds'
            tokens.size == 2
            tokens.remainingTextUnits == 0
        }
    }

    def "a token without text is accepted when the text allowance is spent"() {
        given:
        def tokens = tokensWith(3L)
        tokens.append(JsonToken.STRING, 'abcdef', ORIGIN, -1L, -1L)

        when:
        tokens.append(JsonToken.NULL, null, ORIGIN, -1L, -1L)

        then:
        verifyAll {
            tokens.size == 2
            tokens.remainingTextUnits == 0
        }
    }

    def "text longer than the whole allowance is refused on an empty store"() {
        given:
        def tokens = tokensWith(1L)

        when:
        tokens.append(JsonToken.STRING, 'abc', ORIGIN, -1L, -1L)

        then:
        thrown(IllegalStateException)
        tokens.size == 0
    }

    def "a container opened at the depth limit is refused and one below it is accepted"() {
        given:
        def tokens = tokensWith(10L, 1)
        tokens.append(opener, null, ORIGIN, -1L, -1L)

        when:
        tokens.append(second, null, ORIGIN, -1L, -1L)

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'retained container is outside the capture bounds'
            tokens.size == 1
            tokens.depth == 1
        }

        where:
        opener                 | second
        JsonToken.START_ARRAY  | JsonToken.START_ARRAY
        JsonToken.START_ARRAY  | JsonToken.START_OBJECT
        JsonToken.START_OBJECT | JsonToken.START_ARRAY
        JsonToken.START_OBJECT | JsonToken.START_OBJECT
    }

    def "scalars at the depth limit and closing tokens there are accepted"() {
        given:
        def tokens = tokensWith(10L, 1)
        tokens.append(JsonToken.START_ARRAY, null, ORIGIN, -1L, -1L)

        when:
        tokens.append(JsonToken.NUMBER, '1', ORIGIN, -1L, -1L)
        tokens.append(JsonToken.END_ARRAY, null, ORIGIN, -1L, -1L)

        then:
        verifyAll {
            tokens.size == 3
            tokens.depth == 0
        }
    }

    def "a depth limit of zero refuses every container but not a scalar"() {
        given:
        def tokens = tokensWith(10L, 0)
        tokens.append(JsonToken.NULL, null, ORIGIN, -1L, -1L)

        when:
        tokens.append(JsonToken.START_ARRAY, null, ORIGIN, -1L, -1L)

        then:
        thrown(IllegalStateException)
        tokens.size == 1
    }

    def "a closing token with no open container is refused for #closing"() {
        given:
        def tokens = tokensWith(10L)
        tokens.append(JsonToken.NULL, null, ORIGIN, -1L, -1L)

        when:
        tokens.append(closing, null, ORIGIN, -1L, -1L)

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'retained container is outside the capture bounds'
            tokens.size == 1
            tokens.depth == 0
        }

        where:
        closing << [JsonToken.END_ARRAY, JsonToken.END_OBJECT]
    }

    def "row storage starts at sixteen rows, doubles when full and never exceeds the row limit"() {
        given:
        def tokens = tokensWith(rowLimit)

        when:
        appended.times { tokens.append(JsonToken.NULL, null, ORIGIN, -1L, -1L) }

        then:
        verifyAll {
            tokens.rows.length == capacity
            tokens.endpoints.length == capacity
        }

        where:
        rowLimit | appended || capacity
        100L     | 1        || INITIAL_CAPACITY
        100L     | 16       || INITIAL_CAPACITY
        100L     | 17       || 32
        100L     | 33       || 64
        20L      | 17       || 20
        3L       | 1        || 3
        3L       | 3        || 3
    }

    def "growth keeps every earlier row and its end index"() {
        given:
        def tokens = tokensWith(100L)
        tokens.append(JsonToken.START_ARRAY, null, ORIGIN, -1L, -1L)
        (1..20).each { tokens.append(JsonToken.NUMBER, "$it".toString(), ORIGIN, -1L, -1L) }
        tokens.append(JsonToken.END_ARRAY, null, ORIGIN, -1L, -1L)

        expect:
        verifyAll {
            tokens.endIndex(0) == 21
            (1..20).every { tokens.text(it) == "$it".toString() && tokens.endIndex(it) == it }
            tokens.token(21) == JsonToken.END_ARRAY
        }
    }

    def "sealing an empty store is refused"() {
        given:
        def tokens = tokensWith(10L)

        when:
        tokens.seal()

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'retained value is incomplete'
    }

    def "sealing with an open container is refused and appending stays possible"() {
        given:
        def tokens = tokensWith(10L)
        tokens.append(JsonToken.START_OBJECT, null, ORIGIN, -1L, -1L)

        when:
        tokens.seal()

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'retained value is incomplete'
            tokens.state.name() == 'CAPTURING'
            tokens.depth == 1
        }
    }

    def "sealing twice is refused"() {
        given:
        def tokens = tokensWith(10L)
        tokens.append(JsonToken.NULL, null, ORIGIN, -1L, -1L)
        tokens.seal()

        when:
        tokens.seal()

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'retained value is incomplete'
    }
}
