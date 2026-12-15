package org.libprunus.document.rendering

import spock.lang.Specification

class ScalarKindSpec extends Specification {

    def "keeps line shape and scalar kinds distinguishable before resolution"() {
        given:
        def expected = ['ONE_LINE_TEXT', 'MULTI_LINE_TEXT', 'BOOLEAN', 'NUMBER', 'DATE', 'INSTANT', 'SCALAR_TEXT']

        when:
        def actual = ScalarKind.values()*.name()
        def resolutions = ScalarKind.values().collect { Renderings.resolve(it, Optional.empty()) }
        def oneLine = Renderings.resolve(ScalarKind.ONE_LINE_TEXT, Optional.empty())
        def multiLine = Renderings.resolve(ScalarKind.MULTI_LINE_TEXT, Optional.empty())

        then:
        verifyAll {
            !actual.isEmpty()
            actual.size() == expected.size()
            actual == expected
            resolutions.size() == expected.size()
            oneLine == new RenderResolution.Resolved(RenderKind.TEXT)
            multiLine == new RenderResolution.Resolved(RenderKind.MARKDOWN)
            oneLine != multiLine
        }
    }
}
