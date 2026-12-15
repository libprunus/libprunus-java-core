package org.libprunus.json

import static org.libprunus.json.fixture.JsonReaderFixture.reachable

import spock.lang.Specification

class DuplicateNamesSpec extends Specification {

    private static final int WIDE_SCOPE_WIDTH = 40
    private static final int RETAINED_SIZE_RATIO = 4

    private static DuplicateNames scopeWithNames(String prefix, int count) {
        def workSet = new DuplicateNames()
        workSet.pushObject()
        count.times { workSet.add(prefix + it) }
        workSet
    }

    private static void fillAndCloseScope(DuplicateNames workSet, int count) {
        workSet.pushObject()
        count.times { workSet.add('member-' + it) }
        workSet.popObject()
    }

    def "containerBoundary opens and closes an object scope only when names are checked"() {
        given:
        def workSet = new DuplicateNames()

        when:
        workSet.containerBoundary(JsonToken.START_OBJECT, true)
        def first = workSet.add('a')
        def repeated = workSet.add('a')
        workSet.containerBoundary(JsonToken.END_OBJECT, true)
        workSet.containerBoundary(JsonToken.START_OBJECT, true)
        def afterReopen = workSet.add('a')

        then:
        verifyAll {
            first
            !repeated
            afterReopen
        }
    }

    def "containerBoundary with unchecked names ignores every token and opens no scope"() {
        given:
        def workSet = new DuplicateNames()

        when:
        workSet.containerBoundary(token, false)

        then:
        verifyAll {
            workSet.@activeDepth == 0
            workSet.@reusable.isEmpty()
        }

        where:
        token << JsonToken.values().toList()
    }

    def "containerBoundary on an array boundary leaves the object scopes unchanged"() {
        given:
        def workSet = scopeWithNames('kept-', 1)

        when:
        workSet.containerBoundary(token, true)

        then:
        verifyAll {
            workSet.@activeDepth == 1
            !workSet.add('kept-0')
        }

        where:
        token << [JsonToken.START_ARRAY, JsonToken.END_ARRAY]
    }

    def "containerBoundary refuses a token that is not a container boundary when names are checked"() {
        given:
        def workSet = scopeWithNames('kept-', 1)

        when:
        workSet.containerBoundary(token, true)

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'token is not a container boundary'
            workSet.@activeDepth == 1
            !workSet.add('kept-0')
        }

        where:
        token << JsonToken.values().toList() - [JsonToken.START_OBJECT, JsonToken.END_OBJECT, JsonToken.START_ARRAY, JsonToken.END_ARRAY]
    }

    def "an add reports a repeated name as refused and a distinct name as new within one object"() {
        given:
        def workSet = new DuplicateNames()
        workSet.pushObject()

        when:
        def results = ['a', 'b', 'a', 'b', 'c'].collect { workSet.add(it) }

        then:
        results == [true, true, false, false, true]
    }

    def "popObject without an open object is refused and leaves the work set usable"() {
        given:
        def workSet = new DuplicateNames()

        when:
        workSet.popObject()

        then:
        def failure = thrown(IllegalStateException)
        verifyAll {
            failure.message == 'no object scope is open'
            workSet.@activeDepth == 0
        }
    }

    def "a duplicate table keeps the outer object's names while an inner object opens and closes"() {
        given:
        def workSet = new DuplicateNames()
        workSet.pushObject()
        workSet.add('outer-key')
        workSet.pushObject()
        workSet.add('inner-key')

        when:
        workSet.popObject()
        def duplicateOfOuter = workSet.add('outer-key')
        def innerNameReusable = workSet.add('inner-key')

        then:
        verifyAll {
            !duplicateOfOuter
            innerNameReusable
            workSet.@activeDepth == 1
        }
    }

    def "a popped object releases every name it held and clears its storage"() {
        given:
        def workSet = scopeWithNames('closed-', WIDE_SCOPE_WIDTH)
        assert reachable(workSet).findAll { it instanceof String && it.startsWith('closed-') }.size() == WIDE_SCOPE_WIDTH

        when:
        workSet.popObject()

        then:
        verifyAll {
            workSet.@activeDepth == 0
            workSet.@reusable.every { it.@names.isEmpty() }
            reachable(workSet).findAll { it instanceof String && it.startsWith('closed-') }.isEmpty()
        }
    }

    def "clear closes every open object and releases all their names"() {
        given:
        def workSet = scopeWithNames('outer-', 3)
        workSet.pushObject()
        workSet.add('inner-0')

        when:
        workSet.clear()
        workSet.pushObject()

        then:
        verifyAll {
            workSet.@activeDepth == 1
            workSet.@reusable.every { it.@names.isEmpty() }
            workSet.add('outer-0')
            workSet.add('inner-0')
        }
    }

    def "consecutive sibling objects reuse the storage of their depth and never add a second one"() {
        given:
        def workSet = new DuplicateNames()
        fillAndCloseScope(workSet, WIDE_SCOPE_WIDTH)
        def firstNames = workSet.@reusable[0].@names

        when:
        7.times { fillAndCloseScope(workSet, WIDE_SCOPE_WIDTH) }

        then:
        verifyAll {
            workSet.@reusable.size() == 1
            workSet.@reusable[0].@names.is(firstNames)
        }
    }

    def "each nesting depth owns its own storage"() {
        given:
        def workSet = new DuplicateNames()

        when:
        3.times { workSet.pushObject() }
        def storages = workSet.@reusable.toList()

        then:
        verifyAll {
            storages.size() == 3
            storages*.@names.collect { System.identityHashCode(it) }.toSet().size() == 3
        }
    }

    def "a scope of #size names after a wider scope keeps the retained set when four times its size is not below the peak"() {
        given:
        def workSet = new DuplicateNames()
        fillAndCloseScope(workSet, WIDE_SCOPE_WIDTH)
        def retained = workSet.@reusable[0].@names
        assert workSet.@reusable[0].@peakSize == WIDE_SCOPE_WIDTH

        when:
        fillAndCloseScope(workSet, size)

        then:
        verifyAll {
            size * RETAINED_SIZE_RATIO >= WIDE_SCOPE_WIDTH
            workSet.@reusable[0].@names.is(retained)
            workSet.@reusable[0].@peakSize == WIDE_SCOPE_WIDTH
        }

        where:
        size << [WIDE_SCOPE_WIDTH.intdiv(RETAINED_SIZE_RATIO), WIDE_SCOPE_WIDTH]
    }

    def "a scope of #size names after a wider scope releases the retained set once four times its size falls below the peak"() {
        given:
        def workSet = new DuplicateNames()
        fillAndCloseScope(workSet, WIDE_SCOPE_WIDTH)
        def retained = workSet.@reusable[0].@names

        when:
        fillAndCloseScope(workSet, size)

        then:
        verifyAll {
            size * RETAINED_SIZE_RATIO < WIDE_SCOPE_WIDTH
            !workSet.@reusable[0].@names.is(retained)
            workSet.@reusable[0].@names.isEmpty()
            workSet.@reusable[0].@peakSize == 0
        }

        where:
        size << [1, WIDE_SCOPE_WIDTH.intdiv(RETAINED_SIZE_RATIO) - 1]
    }

    def "an object that closed empty leaves the retained set and its peak untouched"() {
        given:
        def workSet = new DuplicateNames()
        fillAndCloseScope(workSet, WIDE_SCOPE_WIDTH)
        def retained = workSet.@reusable[0].@names

        when:
        fillAndCloseScope(workSet, 0)

        then:
        verifyAll {
            workSet.@reusable[0].@names.is(retained)
            workSet.@reusable[0].@peakSize == WIDE_SCOPE_WIDTH
        }
    }
}
