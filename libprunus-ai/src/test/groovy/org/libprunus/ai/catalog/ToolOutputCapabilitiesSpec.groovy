package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.toolOutputBuilder
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder

import spock.lang.Specification

class ToolOutputCapabilitiesSpec extends Specification {
    def "building tool output capabilities retains text answer support"() {
        given:
        def builder = toolOutputBuilder()

        when:
        def first = builder.build()

        then:
        first.answers() == Set.of(AnswerKind.TEXT)
    }

    def "a spent builder refuses a second build"() {
        given:
        def builder = spentBuilder(toolOutputBuilder())

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }
}
