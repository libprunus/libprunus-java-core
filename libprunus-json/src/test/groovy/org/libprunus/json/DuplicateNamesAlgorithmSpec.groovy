package org.libprunus.json

import static org.libprunus.json.fixture.HashCollisionFixture.collidingNames
import static org.libprunus.json.fixture.HashCollisionFixture.objectText
import static org.libprunus.json.fixture.JsonReaderFixture.drain
import static org.libprunus.json.fixture.JsonReaderFixture.open
import static org.libprunus.json.fixture.JsonTreeFixture.floodTree
import static org.libprunus.json.fixture.JsonTreeGateFixture.ROOMY_LENGTH
import static org.libprunus.json.fixture.JsonTreeGateFixture.limits

import spock.lang.Shared
import spock.lang.Specification

class DuplicateNamesAlgorithmSpec extends Specification {

    private static final int SMALL_BLOCKS = 2
    private static final int LARGE_BLOCKS = 12
    private static final int INSPECTED_BLOCKS = 8
    private static final JsonLimits FLOOD_LIMITS = new JsonLimits(ROOMY_LENGTH, 4)

    @Shared private Map<Integer, List<String>> namesByBlocks = [1, SMALL_BLOCKS, INSPECTED_BLOCKS, LARGE_BLOCKS].collectEntries {
        [(it): List.copyOf(collidingNames(it))]
    }

    def "the flood names are all distinct and share one hash code"() {
        when:
        def names = namesByBlocks[blocks]

        then:
        verifyAll {
            names.size() == 1 << blocks
            names.toSet().size() == names.size()
            names*.hashCode().toSet().size() == 1
        }

        where:
        blocks << [1, INSPECTED_BLOCKS, LARGE_BLOCKS]
    }

    def "the duplicate work set accepts each colliding name once and refuses every repeat"() {
        given:
        def names = namesByBlocks[SMALL_BLOCKS]
        def expected = Collections.nCopies(names.size(), true) + Collections.nCopies(names.size(), false)
        def workSet = new DuplicateNames()
        workSet.pushObject()

        when:
        def added = (names + names).collect { workSet.add(it) }

        then:
        !added.isEmpty()
        added.size() == expected.size()
        added == expected
    }

    def "the reader accepts distinct colliding names in their input order"() {
        given:
        def names = namesByBlocks[SMALL_BLOCKS]
        def reader = open(objectText(names), FLOOD_LIMITS)

        when:
        def seen = drain(reader.cursor())
        def result = reader.finish()

        then:
        def deliveredNames = seen.findAll { it.token == JsonToken.MEMBER_NAME }*.text
        verifyAll {
            result == new JsonReadResult.Accepted()
            deliveredNames.size() == names.size() && !deliveredNames.isEmpty()
            deliveredNames == names
        }
    }

    def "the tree gate accepts an object with distinct colliding names"() {
        given:
        def tree = floodTree(namesByBlocks[SMALL_BLOCKS])

        when:
        def result = JsonTreeGate.check(tree, limits(ROOMY_LENGTH), [])

        then:
        result instanceof JsonTreeResult.Accepted
    }

    def "the reader refuses the repeat of a colliding name at its second occurrence and not an earlier collision"() {
        given:
        def names = namesByBlocks[LARGE_BLOCKS]
        def repeated = names[names.size().intdiv(2)]
        def text = objectText(names).replaceFirst('}$', ',"' + repeated + '":0}')
        def reader = open(text, FLOOD_LIMITS)

        when:
        def cursor = reader.cursor()
        def delivered = 0
        while (cursor.next()) {
            delivered++
        }
        def result = reader.finish()

        then:
        verifyAll {
            result instanceof JsonReadResult.Rejected
            result.kind() == JsonFailure.DUPLICATE_MEMBER
            result.position() == new LineColumn(1L, text.lastIndexOf('"' + repeated + '"') + 1L)
            delivered == 1 + 2 * names.size()
        }
    }

    def "the tree gate refuses the repeat of a colliding name at the member that repeats it"() {
        given:
        def names = namesByBlocks[LARGE_BLOCKS]
        def tree = floodTree(names + names[names.size().intdiv(2)])

        when:
        def result = JsonTreeGate.check(tree, limits(ROOMY_LENGTH), [])

        then:
        verifyAll {
            result instanceof JsonTreeResult.Rejected
            result.kind() == JsonTreeResult.Kind.DUPLICATE_MEMBER
            result.position().slots() == [names.size()]
        }
    }
}
