package org.libprunus.json

import static org.libprunus.json.fixture.JsonTreeFixture.objectDag
import static org.libprunus.json.fixture.JsonTreeFixture.objectMembers
import static org.libprunus.json.fixture.JsonTreeFixture.objectNonAdjacentDag

import spock.lang.Specification

class JsonObjectSpec extends Specification {

    static final String COLLIDING_FIRST = 'Aa'
    static final String COLLIDING_SECOND = 'BB'
    static final String HASH_MINUS_31 = 'HFkrqlYW盿'
    static final String HASH_MINUS_30 = 'HFkrqlYW眀'
    static final int EQUALS_DEPTH = 6

    def "constructing an empty object exposes an empty member sequence"() {
        given:
        List<JsonMember> sourceMembers = []

        when:
        def members = new JsonObject(sourceMembers).members()

        then:
        members.isEmpty()
    }

    def "constructing an object preserves all members in the supplied order for #scenario"() {
        given:
        def sourceMembers = new ArrayList<>(expectedMembers)

        when:
        def members = new JsonObject(sourceMembers).members()

        then:
        members.size() == expectedMembers.size() && !members.isEmpty()
        members.equals(expectedMembers)

        where:
        scenario         | expectedMembers
        'distinct names' | objectMembers()
        'repeated names' | [new JsonMember('key', new JsonString('a')), new JsonMember('key', new JsonString('b'))]
        'reversed order' | objectMembers().reverse()
    }

    def "constructing an object with #invalidInput throws and leaves the input list unchanged"() {
        given:
        def originalMembers = sourceMembers == null ? null : new ArrayList<>(sourceMembers)

        when:
        new JsonObject(sourceMembers)

        then:
        thrown(expectedException)
        verifyAll {
            sourceMembers == null || (sourceMembers.size() == originalMembers.size() && !sourceMembers.isEmpty())
            Objects.equals(sourceMembers, originalMembers)
        }

        where:
        invalidInput        | sourceMembers                  || expectedException
        'a Java-null list'  | null                           || NullPointerException
        'a Java-null entry' | [objectMembers().get(0), null] || NullPointerException
    }

    def "replacing swapping and appending source members after construction leaves the member snapshot in its original order"() {
        given:
        def expectedMembers = objectMembers()
        def sourceMembers = new ArrayList<>(expectedMembers)
        def object = new JsonObject(sourceMembers)
        def replacement = new JsonMember('replacement', JsonBoolean.FALSE)
        def appended = new JsonMember('appended', JsonNull.NULL)

        when:
        sourceMembers.set(0, replacement)
        Collections.swap(sourceMembers, 0, 1)
        sourceMembers.add(appended)
        def members = object.members()

        then:
        members.size() == expectedMembers.size() && !members.isEmpty()
        members.equals(expectedMembers)
    }

    def "replacing a member through the returned list throws and leaves the list unchanged"() {
        given:
        def expectedMembers = objectMembers()
        def members = new JsonObject(new ArrayList<>(expectedMembers)).members()
        def replacement = new JsonMember('replacement', JsonBoolean.FALSE)

        when:
        members.set(0, replacement)

        then:
        thrown(UnsupportedOperationException)
        members.size() == expectedMembers.size() && !members.isEmpty()
        members.equals(expectedMembers)
    }

    def "appending a member through the returned list throws and leaves the list unchanged"() {
        given:
        def expectedMembers = objectMembers()
        def members = new JsonObject(new ArrayList<>(expectedMembers)).members()
        def appended = new JsonMember('appended', JsonNull.NULL)

        when:
        members.add(appended)

        then:
        thrown(UnsupportedOperationException)
        members.size() == expectedMembers.size() && !members.isEmpty()
        members.equals(expectedMembers)
    }

    def "independently constructed objects with equal ordered members are equal in both directions and share a hash"() {
        given:
        def first = new JsonObject(objectMembers())
        def second = new JsonObject(objectMembers())

        when:
        def forward = first.equals(second)
        def backward = second.equals(first)
        def firstHash = first.hashCode()
        def secondHash = second.hashCode()

        then:
        verifyAll {
            forward
            backward
            firstHash == secondHash
        }
    }

    def "an object is unequal to #scenario"() {
        given:
        def object = new JsonObject(objectMembers())

        when:
        def equal = object.equals(other)

        then:
        !equal

        where:
        scenario                              | other
        'Java null'                           | null
        'an array with equal-looking content' | new JsonArray([new JsonString('a'), new JsonString('b')])
    }

    def "the object's members, equality and hash use the construction snapshot after the source grows"() {
        given:
        def expectedMembers = objectMembers()
        def sourceMembers = new ArrayList<>(expectedMembers)
        def object = new JsonObject(sourceMembers)
        def expected = new JsonObject(expectedMembers)

        when:
        sourceMembers.add(new JsonMember('appended', JsonNull.NULL))

        then:
        verifyAll {
            object.members().size() == expectedMembers.size() && !object.members().isEmpty()
            object.members().equals(expectedMembers)
            object.equals(expected)
            object.hashCode() == expectedMembers.hashCode()
        }
    }

    def "objects with #difference are unequal in both directions and each public hash matches its member sequence hash"() {
        given:
        def first = new JsonObject(objectMembers())
        def second = new JsonObject(secondMembers)
        def firstSequenceHash = first.members().hashCode()
        def secondSequenceHash = second.members().hashCode()
        assert firstSequenceHash != secondSequenceHash

        when:
        def forward = first.equals(second)
        def backward = second.equals(first)
        def firstHash = first.hashCode()
        def secondHash = second.hashCode()

        then:
        verifyAll {
            !forward
            !backward
            firstHash == firstSequenceHash
            secondHash == secondSequenceHash
        }

        where:
        difference                 | secondMembers
        'reversed member order'    | objectMembers().reverse()
        'one changed member value' | objectMembers(new JsonString('c'))
    }

    def "equals of independently built shared-subtree objects is #expected when #difference"() {
        when:
        def result = left.equals(right)

        then:
        result == expected

        where:
        difference                   | left                                                    | right                                                              || expected
        'adjacent graphs are equal'  | objectDag(new JsonString('bottom'), EQUALS_DEPTH)        | objectDag(new JsonString('bottom'), EQUALS_DEPTH)                  || true
        'adjacent bottom changes'    | objectDag(new JsonString('bottom'), EQUALS_DEPTH)        | objectDag(new JsonString('changed'), EQUALS_DEPTH)                 || false
        'non-adjacent graphs equal'  | objectNonAdjacentDag(new JsonString('bottom'), EQUALS_DEPTH) | objectNonAdjacentDag(new JsonString('bottom'), EQUALS_DEPTH)   || true
        'non-adjacent bottom changes'| objectNonAdjacentDag(new JsonString('bottom'), EQUALS_DEPTH) | objectNonAdjacentDag(new JsonString('changed'), EQUALS_DEPTH)  || false
    }

    def "objects holding the same subtree instance are equal and share the hash of equal graphs"() {
        given:
        def subtree = objectDag(new JsonString('bottom'), EQUALS_DEPTH)

        when:
        def equalGraphs = new JsonObject([new JsonMember("k", subtree)]).equals(new JsonObject([new JsonMember("k", subtree)]))
        def hashesEqual = new JsonObject([new JsonMember("k", subtree)]).hashCode() == new JsonObject([new JsonMember("k", subtree)]).hashCode()

        then:
        verifyAll {
            equalGraphs
            hashesEqual
        }
    }

    def "an object whose real hash is zero reports zero on every call and still equals its twin"() {
        given:
        def object = new JsonObject([new JsonMember('', new JsonString(HASH_MINUS_31))])
        def twin = new JsonObject([new JsonMember('', new JsonString(HASH_MINUS_31))])
        assert object.members().hashCode() == 0

        when:
        def firstHash = object.hashCode()
        def secondHash = object.hashCode()
        def equalToTwin = object.equals(twin)

        then:
        verifyAll {
            firstHash == 0
            secondHash == 0
            equalToTwin
        }
    }

    def "objects with colliding member names are compared by their names and are unequal"() {
        given:
        def first = new JsonObject([new JsonMember(COLLIDING_FIRST, JsonNull.NULL)])
        def second = new JsonObject([new JsonMember(COLLIDING_SECOND, JsonNull.NULL)])
        assert first.hashCode() == second.hashCode()

        when:
        def forward = first.equals(second)
        def backward = second.equals(first)

        then:
        verifyAll {
            !forward
            !backward
        }
    }

    def "objects with colliding member values are compared by their values and are unequal"() {
        given:
        def first = new JsonObject([new JsonMember('k', new JsonString(COLLIDING_FIRST))])
        def second = new JsonObject([new JsonMember('k', new JsonString(COLLIDING_SECOND))])
        assert first.hashCode() == second.hashCode()

        when:
        def forward = first.equals(second)
        def backward = second.equals(first)

        then:
        verifyAll {
            !forward
            !backward
        }
    }

    def "objects of different sizes with equal hashes are unequal"() {
        given:
        def empty = new JsonObject([])
        def single = new JsonObject([new JsonMember('', new JsonString(HASH_MINUS_30))])
        assert empty.hashCode() == single.hashCode()

        when:
        def forward = empty.equals(single)
        def backward = single.equals(empty)

        then:
        verifyAll {
            !forward
            !backward
        }
    }

    def "an object equals itself and is unequal to a value of another variant"() {
        given:
        def object = new JsonObject(objectMembers())

        when:
        def equalToItself = object.equals(object)
        def equalToString = object.equals(new JsonString('a'))

        then:
        verifyAll {
            equalToItself
            !equalToString
        }
    }
}
