package org.libprunus.json

import static org.libprunus.json.fixture.JsonCharacterFaults.escapeOf
import static org.libprunus.json.fixture.JsonReaderFixture.ROOMY
import static org.libprunus.json.fixture.JsonReaderFixture.bytesOf
import static org.libprunus.json.fixture.JsonReaderFixture.columnOfFirst
import static org.libprunus.json.fixture.JsonReaderFixture.drain
import static org.libprunus.json.fixture.JsonReaderFixture.open
import static org.libprunus.json.fixture.JsonReaderFixture.reachable
import static org.libprunus.json.fixture.JsonReaderFixture.rejection
import static org.libprunus.json.fixture.JsonReaderFixture.tokensOf
import static org.libprunus.json.fixture.JsonReaderFixture.utf8

import spock.lang.Specification

class JsonReaderDuplicateNamesSpec extends Specification {

    private static final String ESCAPED_A = escapeOf(0x61)
    private static final String ESCAPED_B = escapeOf(0x62)
    private static final String SPLIT_DUPLICATE_NAME_TEXT = '{"abcdef":1,"abc' + escapeOf(0x64) + 'ef":2}'
    private static final JsonReadResult ACCEPTED = new JsonReadResult.Accepted()
    private static final int WIDTH = 16
    private static final long COLON_NOT_FITTING = 10L
    private static final long CLOSING_QUOTE_NOT_FITTING = COLON_NOT_FITTING - 1L
    private static final long COLON_FITTING = COLON_NOT_FITTING + 1L
    private static final long WHOLE_DOCUMENT = 13L
    private static final JsonLimits WIDE = new JsonLimits(1_000_000L, 8)

    def "a duplicate key is charged through its closing quote before the duplicate check, with budget #budget"() {
        given:
        def reader = open('{"a":1,"a":2}', new JsonLimits(budget, 1))

        when:
        drain(reader.cursor())
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            rejected.kind() == kind
            rejected.position() == new LineColumn(1L, column)
        }

        where:
        budget                    || kind                         | column
        CLOSING_QUOTE_NOT_FITTING || JsonFailure.TEXT_LENGTH      | 10L
        WHOLE_DOCUMENT            || JsonFailure.DUPLICATE_MEMBER | 8L
    }

    def "a duplicate key whose closing quote fits the budget is refused as a duplicate at its opening quote when the colon #colonFits, with budget #budget"() {
        given:
        def reader = open('{"a":1,"a":2}', new JsonLimits(budget, 1))

        when:
        drain(reader.cursor())
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            rejected.kind() == JsonFailure.DUPLICATE_MEMBER
            rejected.position() == new LineColumn(1L, 8L)
        }

        where:
        budget            | colonFits
        COLON_NOT_FITTING | 'does not fit'
        COLON_FITTING     | 'fits'
    }

    def "a parent and a child object each keep their own member name a"() {
        given:
        def reader = open('{"a":1,"child":{"a":2},"b":3}')

        when:
        def seen = drain(reader.cursor())

        then:
        verifyAll {
            seen.findAll { it.token == JsonToken.MEMBER_NAME }*.text == ['a', 'child', 'a', 'b']
            reader.finish() == ACCEPTED
        }
    }

    def "a parent name repeated by an escaped spelling is refused after the whole child object was consumed"() {
        given:
        def text = '{"a":1,"child":{"a":2},"' + ESCAPED_A + '":3}'
        def reader = open(text)

        when:
        def seen = drain(reader.cursor())
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            tokensOf(seen) == [
                JsonToken.START_OBJECT, JsonToken.MEMBER_NAME, JsonToken.NUMBER,
                JsonToken.MEMBER_NAME, JsonToken.START_OBJECT, JsonToken.MEMBER_NAME, JsonToken.NUMBER,
                JsonToken.END_OBJECT
            ]
            rejected.kind() == JsonFailure.DUPLICATE_MEMBER
            rejected.position() == new LineColumn(1L, columnOfFirst(text, '"' + ESCAPED_A))
        }
    }

    def "distinct names in a parent and its child keep both of their b names"() {
        given:
        def reader = open('{"a":1,"child":{"b":2},"b":3}')

        when:
        def seen = drain(reader.cursor())

        then:
        verifyAll {
            seen.findAll { it.token == JsonToken.MEMBER_NAME }*.text == ['a', 'child', 'b', 'b']
            reader.finish() == ACCEPTED
        }
    }

    def "the parent's last name rewritten to a repeat of a is refused after the child with the unrelated name b"() {
        given:
        def text = '{"a":1,"child":{"b":2},"' + ESCAPED_A + '":3}'
        def reader = open(text)

        when:
        def seen = drain(reader.cursor())
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            seen.last().token == JsonToken.END_OBJECT
            seen.size() == 8
            rejected.kind() == JsonFailure.DUPLICATE_MEMBER
            rejected.position() == new LineColumn(1L, columnOfFirst(text, '"' + ESCAPED_A))
        }
    }

    def "a second b appended to the child is refused at that member while the parent has no repeat"() {
        given:
        def text = '{"a":1,"child":{"b":2,"' + ESCAPED_B + '":4},"b":3}'
        def reader = open(text)

        when:
        def seen = drain(reader.cursor())
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            seen.last().token == JsonToken.NUMBER
            seen.last().text == '2'
            rejected.kind() == JsonFailure.DUPLICATE_MEMBER
            rejected.position() == new LineColumn(1L, columnOfFirst(text, '"' + ESCAPED_B))
        }
    }

    def "a repeated name decoded across a chunk boundary at byte #splitIndex is refused at its second occurrence"() {
        given:
        def content = utf8(SPLIT_DUPLICATE_NAME_TEXT)
        def reader = JsonReader.fromChunks(RecordingChunkSource.splitAt(content, splitIndex), bytesOf(content), ROOMY)

        when:
        drain(reader.cursor())
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            rejected.kind() == JsonFailure.DUPLICATE_MEMBER
            rejected.position() == new LineColumn(1L, 13L)
        }

        where:
        splitIndex << (1..<SPLIT_DUPLICATE_NAME_TEXT.length())
    }

    def "a long active name repeated with its last character escaped is refused at the second occurrence"() {
        given:
        def name = 'k' * 5000
        def content = utf8('{"' + name + '":1,"' + name.substring(0, 4999) + escapeOf(0x6B) + '":2}')
        def reader = JsonReader.fromChunks(RecordingChunkSource.splitEvery(content, 1000), bytesOf(content), WIDE)

        when:
        def seen = drain(reader.cursor())
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            seen.size() == 3
            seen[1].text == name
            rejected.kind() == JsonFailure.DUPLICATE_MEMBER
            rejected.position() == new LineColumn(1L, 5007L)
        }
    }

    def "a repeated name after a long string value is refused at the second occurrence"() {
        given:
        def text = '{"a":"' + 'x' * 5000 + '","a":1}'
        def content = utf8(text)
        def reader = JsonReader.fromChunks(RecordingChunkSource.splitEvery(content, 777), bytesOf(content), WIDE)

        when:
        def seen = drain(reader.cursor())
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            seen.size() == 3
            seen[2].text.length() == 5000
            rejected.kind() == JsonFailure.DUPLICATE_MEMBER
            rejected.position() == new LineColumn(1L, columnOfFirst(text, ',"a":1') + 1L)
        }
    }

    def "wide sibling objects sharing some names are all accepted with no state carried between them"() {
        given:
        def reader = open(siblings(4), WIDE)

        when:
        def seen = drain(reader.cursor())

        then:
        verifyAll {
            seen.count { it.token == JsonToken.MEMBER_NAME } == 4 * WIDTH
            seen.count { it.token == JsonToken.START_OBJECT } == 4
            reader.finish() == ACCEPTED
        }
    }

    def "a name repeated inside the second sibling only is refused there and not for names the first sibling used"() {
        given:
        def text = '[{"x":1,"y":2},{"x":1,"y":2,"x":3}]'
        def reader = open(text, WIDE)

        when:
        drain(reader.cursor())
        def rejected = rejection(reader.finish())

        then:
        verifyAll {
            rejected.kind() == JsonFailure.DUPLICATE_MEMBER
            rejected.position() == new LineColumn(1L, columnOfFirst(text, ',"x":3') + 1L)
        }
    }

    def "after a sibling object closes the work set holds none of its names, while it held them before"() {
        given:
        def reader = open(siblings(3), WIDE)
        def cursor = reader.cursor()
        int memberNames = 0
        while (memberNames < 9) {
            cursor.next()
            memberNames += cursor.token() == JsonToken.MEMBER_NAME ? 1 : 0
        }
        def workSet = reader.@tokens.@duplicateNames
        def heldWhileOpen = workSet.@reusable[0].@names.toList()

        when:
        while (cursor.token() != JsonToken.END_OBJECT) {
            cursor.next()
        }

        then:
        verifyAll {
            heldWhileOpen.contains('first-only-0')
            workSet.@activeDepth == 0
            workSet.@reusable.every { it.@names.isEmpty() }
            namesReachable(workSet).findAll { it.startsWith('first-only-') }.isEmpty()
        }
    }

    private static Set<String> namesReachable(Object workSet) {
        reachable(workSet).findAll { it instanceof String } as Set<String>
    }

    private static String siblings(int count) {
        List<String> objects = []
        for (int sibling = 0; sibling < count; sibling++) {
            List<String> members = []
            for (int member = 0; member < WIDTH; member++) {
                String name = member < WIDTH / 2 ? "shared-${member + sibling}" : "${sibling == 0 ? 'first-only' : 'own-' + sibling}-${member - WIDTH.intdiv(2)}"
                members << '"' + name + '":' + member
            }
            objects << '{' + members.join(',') + '}'
        }
        '[' + objects.join(',') + ']'
    }
}
