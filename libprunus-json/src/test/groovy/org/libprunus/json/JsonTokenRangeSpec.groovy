package org.libprunus.json

import static org.libprunus.json.fixture.JsonReaderFixture.RETAINED_BUDGET
import static org.libprunus.json.fixture.JsonReaderFixture.drain
import static org.libprunus.json.fixture.JsonReaderFixture.observe
import static org.libprunus.json.fixture.JsonReaderFixture.open
import static org.libprunus.json.fixture.JsonReaderFixture.rejection
import static org.libprunus.json.fixture.JsonReaderFixture.retainElements
import static org.libprunus.json.fixture.JsonReaderFixture.tokensOf

import spock.lang.Specification

class JsonTokenRangeSpec extends Specification {

    private static final String DOCUMENT = '{"a":[1,{"b":null}],"c":"x"}'
    private static final String MULTILINE_DOCUMENT = '{\r\n  "a": [1,\r\n  {"b😀": "x"}],\r\n  "c": null\r\n}'

    def "a replay cursor delivers the retained tokens with the texts and positions of the original read"() {
        given:
        def range = retainAt(DOCUMENT, 3)

        when:
        def seen = drain(range.cursor())

        then:
        verifyAll {
            tokensOf(seen) == [
                JsonToken.START_ARRAY, JsonToken.NUMBER, JsonToken.START_OBJECT, JsonToken.MEMBER_NAME,
                JsonToken.NULL, JsonToken.END_OBJECT, JsonToken.END_ARRAY
            ]
            seen*.column == [6L, 7L, 9L, 10L, 14L, 18L, 19L]
            seen*.text == [null, '1', null, 'b', null, null, null]
        }
    }

    def "replaying a whole root over several lines equals the tokens of the online read"() {
        given:
        def online = drain(open(MULTILINE_DOCUMENT).cursor())
        def reader = open(MULTILINE_DOCUMENT)
        def cursor = reader.cursor()
        cursor.next()
        def range = cursor.retainValue()

        when:
        def replayed = drain(range.cursor())

        then:
        verifyAll {
            online.size() == 12
            replayed.toString() == online.toString()
            replayed.last().line == 5L
        }
    }

    def "each request for a cursor starts a fresh traversal, and two cursors advance independently"() {
        given:
        def range = retainAt(DOCUMENT, 3)
        def first = range.cursor()
        def second = range.cursor()

        when:
        first.next()
        first.next()
        first.next()
        second.next()

        then:
        verifyAll {
            first.token() == JsonToken.START_OBJECT
            second.token() == JsonToken.START_ARRAY
            drain(range.cursor()).size() == 7
        }
    }

    def "a replay cursor stops after the range end while the online cursor continues with the following member"() {
        given:
        def reader = open(DOCUMENT)
        def cursor = reader.cursor()
        3.times { cursor.next() }
        def range = cursor.retainValue()
        def replay = range.cursor()
        drain(replay)

        when:
        def replayAdvances = replay.next()
        cursor.next()
        def following = observe(cursor)

        then:
        verifyAll {
            !replayAdvances
            replay.token() == JsonToken.END_ARRAY
            following.token == JsonToken.MEMBER_NAME
            following.text == 'c'
        }
    }

    def "skipping an array in a replay jumps to its closer, and the next token is outside the range only when the range ends"() {
        given:
        def replay = retainAt(DOCUMENT, 3).cursor()
        replay.next()

        when:
        def skipped = replay.skipValue()
        def closer = observe(replay)
        def hasMore = replay.next()

        then:
        verifyAll {
            skipped
            closer.token == JsonToken.END_ARRAY
            closer.column == 19L
            !hasMore
        }
    }

    def "skipping a nested object in a replay continues with the enclosing array's closer"() {
        given:
        def replay = retainAt(DOCUMENT, 3).cursor()
        3.times { replay.next() }

        when:
        def skipped = replay.skipValue()
        def objectCloser = observe(replay)
        replay.next()
        def arrayCloser = observe(replay)

        then:
        verifyAll {
            skipped
            objectCloser.token == JsonToken.END_OBJECT
            objectCloser.column == 18L
            arrayCloser.token == JsonToken.END_ARRAY
            arrayCloser.column == 19L
        }
    }

    def "skipping a scalar in a replay leaves the cursor on it"() {
        given:
        def replay = retainAt(DOCUMENT, 3).cursor()
        2.times { replay.next() }

        when:
        def skipped = replay.skipValue()

        then:
        verifyAll {
            skipped
            replay.token() == JsonToken.NUMBER
            replay.text() == '1'
        }
    }

    def "retaining a nested object from a replay shares the stored tokens and replays only that object"() {
        given:
        def replay = retainAt(DOCUMENT, 3).cursor()
        3.times { replay.next() }

        when:
        def nested = replay.retainValue()
        def nestedSeen = drain(nested.cursor())
        def outerCloser = observe(replay)
        replay.next()
        def outerNext = observe(replay)

        then:
        verifyAll {
            tokensOf(nestedSeen) == [JsonToken.START_OBJECT, JsonToken.MEMBER_NAME, JsonToken.NULL, JsonToken.END_OBJECT]
            nestedSeen*.column == [9L, 10L, 14L, 18L]
            outerCloser.token == JsonToken.END_OBJECT
            outerNext.token == JsonToken.END_ARRAY
        }
    }

    def "a nested range stays readable after the cursor it came from has moved on and been exhausted"() {
        given:
        def replay = retainAt(DOCUMENT, 3).cursor()
        3.times { replay.next() }
        def nested = replay.retainValue()
        drain(replay)

        when:
        def seen = drain(nested.cursor())

        then:
        seen.size() == 4
    }

    def "retaining a scalar yields a range of exactly that token"() {
        given:
        def reader = open('[ "s" ,1]')
        def cursor = reader.cursor()
        2.times { cursor.next() }

        when:
        def range = cursor.retainValue()
        def seen = drain(range.cursor())

        then:
        verifyAll {
            tokensOf(seen) == [JsonToken.STRING]
            seen[0].text == 's'
            seen[0].column == 3L
            cursor.token() == JsonToken.STRING
        }
    }

    def "a range read to the end stays valid when the rest of the document turns out to be invalid"() {
        given:
        def reader = open('[[1,2],,]')
        def cursor = reader.cursor()
        2.times { cursor.next() }
        def range = cursor.retainValue()
        drain(cursor)

        when:
        def rejected = rejection(reader.finish())
        def seen = drain(range.cursor())

        then:
        verifyAll {
            rejected.kind() == JsonFailure.JSON_SYNTAX
            rejected.position() == new LineColumn(1L, 8L)
            tokensOf(seen) == [JsonToken.START_ARRAY, JsonToken.NUMBER, JsonToken.NUMBER, JsonToken.END_ARRAY]
            seen*.text == [null, '1', '2', null]
        }
    }

    def "a retained store of #rows rows has equal row and endpoint capacities between its size and the smaller of the budget and twice its size"() {
        given:
        def store = retainElements(rows - 2).@range.@tokens

        when:
        def size = store.@size
        def capacity = store.@rows.size()

        then:
        verifyAll {
            size == rows
            capacity == store.@endpoints.size()
            capacity >= size
            capacity <= Math.min(RETAINED_BUDGET, Math.max(16, 2 * size))
        }

        where:
        rows << [1002, 16002]
    }


    private static JsonTokenRange retainAt(String text, int advances) {
        def cursor = open(text).cursor()
        advances.times { cursor.next() }
        cursor.retainValue()
    }
}
