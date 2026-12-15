package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.SINGLE
import static org.libprunus.ai.catalog.fixture.CatalogTestData.constraintsBuilder
import static org.libprunus.ai.catalog.fixture.CatalogTestData.processing
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder

import spock.lang.Specification

class RouteConstraintsSpec extends Specification {
    def "building route constraints retains the selected cache profile"() {
        given:
        def profile = processing(SINGLE, 1)
        def builder = constraintsBuilder(SINGLE, profile, 1)

        when:
        def first = builder.build()

        then:
        first.cache().profiles() == Set.of(profile.cache())
    }

    def "a spent builder refuses a second build"() {
        given:
        def profile = processing(SINGLE, 1)
        def builder = spentBuilder(constraintsBuilder(SINGLE, profile, 1))

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }
}
