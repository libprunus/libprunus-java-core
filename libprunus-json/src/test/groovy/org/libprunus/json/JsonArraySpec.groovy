package org.libprunus.json

import static org.libprunus.json.fixture.JsonTreeFixture.arrayDag
import static org.libprunus.json.fixture.JsonTreeFixture.arrayElements
import static org.libprunus.json.fixture.JsonTreeFixture.arrayNonAdjacentDag

import spock.lang.Specification

class JsonArraySpec extends Specification {

    static final String COLLIDING_FIRST = 'Aa'
    static final String COLLIDING_SECOND = 'BB'
    static final String HASH_MINUS_31 = 'HFkrqlYW盿'
    static final String HASH_MINUS_30 = 'HFkrqlYW眀'
    static final int EQUALS_DEPTH = 6

    def "constructing an empty array exposes an empty element sequence"() {
        given:
        List<JsonValue> sourceElements = []

        when:
        def elements = new JsonArray(sourceElements).elements()

        then:
        elements.isEmpty()
    }

    def "constructing an array preserves explicit JSON null in its supplied position"() {
        given:
        def expectedElements = arrayElements()
        def sourceElements = new ArrayList<>(expectedElements)

        when:
        def elements = new JsonArray(sourceElements).elements()

        then:
        elements.size() == expectedElements.size() && !elements.isEmpty()
        elements.equals(expectedElements)
    }

    def "constructing an array with #invalidInput throws and leaves the input list unchanged"() {
        given:
        def originalElements = sourceElements == null ? null : new ArrayList<>(sourceElements)

        when:
        new JsonArray(sourceElements)

        then:
        thrown(expectedException)
        verifyAll {
            sourceElements == null || (sourceElements.size() == originalElements.size() && !sourceElements.isEmpty())
            Objects.equals(sourceElements, originalElements)
        }

        where:
        invalidInput        | sourceElements                  || expectedException
        'a Java-null list'  | null                            || NullPointerException
        'a Java-null entry' | [arrayElements().get(0), null] || NullPointerException
    }

    def "replacing swapping and appending source elements after construction leaves the element snapshot in its original order"() {
        given:
        def expectedElements = arrayElements()
        def sourceElements = new ArrayList<>(expectedElements)
        def array = new JsonArray(sourceElements)

        when:
        sourceElements.set(0, JsonBoolean.FALSE)
        Collections.swap(sourceElements, 0, 1)
        sourceElements.add(JsonBoolean.TRUE)
        def elements = array.elements()

        then:
        elements.size() == expectedElements.size() && !elements.isEmpty()
        elements.equals(expectedElements)
    }

    def "replacing an element through the returned list throws and leaves the list unchanged"() {
        given:
        def expectedElements = arrayElements()
        def elements = new JsonArray(new ArrayList<>(expectedElements)).elements()

        when:
        elements.set(0, JsonBoolean.FALSE)

        then:
        thrown(UnsupportedOperationException)
        elements.size() == expectedElements.size() && !elements.isEmpty()
        elements.equals(expectedElements)
    }

    def "appending an element through the returned list throws and leaves the list unchanged"() {
        given:
        def expectedElements = arrayElements()
        def elements = new JsonArray(new ArrayList<>(expectedElements)).elements()

        when:
        elements.add(JsonBoolean.TRUE)

        then:
        thrown(UnsupportedOperationException)
        elements.size() == expectedElements.size() && !elements.isEmpty()
        elements.equals(expectedElements)
    }

    def "the array's elements, equality and hash use the construction snapshot after the source grows"() {
        given:
        def expectedElements = arrayElements()
        def sourceElements = new ArrayList<>(expectedElements)
        def array = new JsonArray(sourceElements)
        def expected = new JsonArray(expectedElements)

        when:
        sourceElements.add(JsonBoolean.TRUE)

        then:
        verifyAll {
            array.elements().size() == expectedElements.size() && !array.elements().isEmpty()
            array.elements().equals(expectedElements)
            array.equals(expected)
            array.hashCode() == expectedElements.hashCode()
        }
    }

    def "independently constructed arrays compare by ordered element values and equal arrays share a hash"() {
        given:
        def first = new JsonArray(arrayElements())
        def second = new JsonArray(otherElements)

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
        otherElements                      || expectedEqual
        arrayElements()                    || true
        arrayElements().reverse()          || false
        arrayElements(JsonBoolean.FALSE)   || false
    }

    def "an array is unequal to #scenario"() {
        given:
        def array = new JsonArray(arrayElements())

        when:
        def equal = array.equals(other)

        then:
        !equal

        where:
        scenario                               | other
        'Java null'                            | null
        'an object with equal-looking content' | new JsonObject([new JsonMember('a', new JsonString('a'))])
    }

    def "equals of independently built shared-subtree arrays is #expected when #difference"() {
        when:
        def result = left.equals(right)

        then:
        result == expected

        where:
        difference                   | left                                                    | right                                                              || expected
        'adjacent graphs are equal'  | arrayDag(new JsonString('bottom'), EQUALS_DEPTH)        | arrayDag(new JsonString('bottom'), EQUALS_DEPTH)                  || true
        'adjacent bottom changes'    | arrayDag(new JsonString('bottom'), EQUALS_DEPTH)        | arrayDag(new JsonString('changed'), EQUALS_DEPTH)                 || false
        'non-adjacent graphs equal'  | arrayNonAdjacentDag(new JsonString('bottom'), EQUALS_DEPTH) | arrayNonAdjacentDag(new JsonString('bottom'), EQUALS_DEPTH)   || true
        'non-adjacent bottom changes'| arrayNonAdjacentDag(new JsonString('bottom'), EQUALS_DEPTH) | arrayNonAdjacentDag(new JsonString('changed'), EQUALS_DEPTH)  || false
    }

    def "arrays holding the same subtree instance are equal and share the hash of equal graphs"() {
        given:
        def subtree = arrayDag(new JsonString('bottom'), EQUALS_DEPTH)

        when:
        def equalGraphs = new JsonArray([subtree, subtree]).equals(new JsonArray([subtree, subtree]))
        def hashesEqual = new JsonArray([subtree, subtree]).hashCode() == new JsonArray([subtree, subtree]).hashCode()

        then:
        verifyAll {
            equalGraphs
            hashesEqual
        }
    }

    def "an array whose real hash is zero reports zero on every call and still equals its twin"() {
        given:
        def array = new JsonArray([new JsonString(HASH_MINUS_31)])
        def twin = new JsonArray([new JsonString(HASH_MINUS_31)])
        assert array.elements().hashCode() == 0

        when:
        def firstHash = array.hashCode()
        def secondHash = array.hashCode()
        def equalToTwin = array.equals(twin)

        then:
        verifyAll {
            firstHash == 0
            secondHash == 0
            equalToTwin
        }
    }

    def "arrays with colliding element hashes are compared by their elements and are unequal"() {
        given:
        def first = new JsonArray([new JsonString(COLLIDING_FIRST)])
        def second = new JsonArray([new JsonString(COLLIDING_SECOND)])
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

    def "arrays of different sizes with equal hashes are unequal"() {
        given:
        def empty = new JsonArray([])
        def single = new JsonArray([new JsonString(HASH_MINUS_30)])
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

    def "an array equals itself and is unequal to a value of another variant"() {
        given:
        def array = new JsonArray(arrayElements())

        when:
        def equalToItself = array.equals(array)
        def equalToString = array.equals(new JsonString('a'))

        then:
        verifyAll {
            equalToItself
            !equalToString
        }
    }
}
