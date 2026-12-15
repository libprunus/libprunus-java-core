package org.libprunus.document.rendering

import spock.lang.Specification

class RenderResolutionSpec extends Specification {

    def "returns a kind for resolved input and a closed invalid intent for widening"() {
        when:
        def resolved = Renderings.resolve(ScalarKind.MULTI_LINE_TEXT, Optional.empty())
        def widened = Renderings.resolve(ScalarKind.ONE_LINE_TEXT, Optional.of(RenderIntent.MARKDOWN))

        then:
        verifyAll {
            resolved instanceof RenderResolution.Resolved
            resolved.kind() == RenderKind.MARKDOWN
            widened instanceof RenderResolution.InvalidIntent
            !(widened instanceof RenderResolution.Resolved)
        }
    }
}
