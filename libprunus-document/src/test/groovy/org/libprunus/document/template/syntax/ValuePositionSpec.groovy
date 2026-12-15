package org.libprunus.document.template.syntax

import spock.lang.Specification

class ValuePositionSpec extends Specification {
    def 'the root has no components and displays as empty text'() {
        expect:
        verifyAll {
            ValuePosition.ROOT.components().empty
            ValuePosition.ROOT.display() == ''
        }
    }

    def 'member and index extend a position without changing the position they extend'() {
        given:
        def parent = ValuePosition.ROOT.member('batch')

        when:
        def child = parent.index(2).member('details')

        then:
        verifyAll {
            parent.components() == [new ValuePosition.Component.Member('batch')]
            child.components() == [new ValuePosition.Component.Member('batch'), new ValuePosition.Component.Index(2),
                                   new ValuePosition.Component.Member('details')]
            child.display() == 'batch[2].details'
        }
    }

    def 'a literal dotted or bracketed name is a different position from the index path that displays the same'() {
        expect:
        verifyAll {
            literal.display() == path.display()
            literal != path
            literal.components().size() == 1
            path.components().size() == 2
        }

        where:
        literal                                    | path
        ValuePosition.ROOT.member('batch.details') | ValuePosition.ROOT.member('batch').member('details')
        ValuePosition.ROOT.member('batch[0]')      | ValuePosition.ROOT.member('batch').index(0)
    }

    def 'positions with the same components are equal and a different index is a different position'() {
        expect:
        verifyAll {
            ValuePosition.ROOT.member('a').index(1) == ValuePosition.ROOT.member('a').index(1)
            ValuePosition.ROOT.member('a').index(1) != ValuePosition.ROOT.member('a').index(2)
        }
    }

    def 'a negative index is refused'() {
        when:
        ValuePosition.ROOT.index(-1)

        then:
        thrown(IllegalArgumentException)
    }

    def 'a null member name is refused'() {
        when:
        ValuePosition.ROOT.member(null)

        then:
        thrown(NullPointerException)
    }

    def 'the components are a copy that later changes to the given list cannot reach'() {
        given:
        def components = [new ValuePosition.Component.Member('a')]
        def position = new ValuePosition(components)

        when:
        components.add(new ValuePosition.Component.Index(0))

        then:
        position.components() == [new ValuePosition.Component.Member('a')]
    }
}
