package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.SINGLE
import static org.libprunus.ai.catalog.fixture.CatalogTestData.residencyBuilder
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder

import spock.lang.Specification

class ResidencyPolicySpec extends Specification {
    def "building a residency policy retains the selected processing identity"() {
        given:
        def builder = residencyBuilder(SINGLE)

        when:
        def first = builder.build()

        then:
        first.processing() == SINGLE.processing()
    }

    def "a spent builder refuses a second build"() {
        given:
        def builder = spentBuilder(residencyBuilder(SINGLE))

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }
}
