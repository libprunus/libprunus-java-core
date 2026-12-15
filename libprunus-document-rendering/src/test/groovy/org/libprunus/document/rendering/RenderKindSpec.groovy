package org.libprunus.document.rendering

import spock.lang.Specification

class RenderKindSpec extends Specification {

    def "exposes exactly the two rendering kinds used by consumers"() {
        given:
        def expected = ['TEXT', 'MARKDOWN']

        when:
        def actual = RenderKind.values()*.name()

        then:
        verifyAll {
            !actual.isEmpty()
            actual.size() == expected.size()
            actual == expected
        }
    }
}
