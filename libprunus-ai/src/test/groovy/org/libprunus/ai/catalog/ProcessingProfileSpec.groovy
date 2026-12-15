package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.SINGLE
import static org.libprunus.ai.catalog.fixture.CatalogTestData.processingBuilder
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder

import spock.lang.Specification

class ProcessingProfileSpec extends Specification {
    def "building a processing profile retains the selected processing identity"() {
        given:
        def builder = processingBuilder(SINGLE, 1)

        when:
        def first = builder.build()

        then:
        first.id() == SINGLE.processing()
    }

    def "a spent builder refuses a second build"() {
        given:
        def builder = spentBuilder(processingBuilder(SINGLE, 1))

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }
}
