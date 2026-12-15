package org.libprunus.document.rendering

import spock.lang.Specification

class RenderIntentSpec extends Specification {

    def "represents both explicit intents while absence stays optional"() {
        given:
        def expected = ['TEXT', 'MARKDOWN']

        when:
        def actual = RenderIntent.values()*.name()
        def absent = Renderings.resolve(ScalarKind.MULTI_LINE_TEXT, Optional.empty())
        def explicitText = Renderings.resolve(ScalarKind.MULTI_LINE_TEXT, Optional.of(RenderIntent.TEXT))

        then:
        verifyAll {
            !actual.isEmpty()
            actual.size() == expected.size()
            actual == expected
            absent == new RenderResolution.Resolved(RenderKind.MARKDOWN)
            explicitText == new RenderResolution.Resolved(RenderKind.TEXT)
            absent != explicitText
        }
    }
}
