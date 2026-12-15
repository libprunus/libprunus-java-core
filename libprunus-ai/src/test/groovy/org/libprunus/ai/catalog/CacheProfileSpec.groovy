package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.cacheProfileBuilder
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder

import spock.lang.Specification

class CacheProfileSpec extends Specification {
    def "building a cache profile retains automatic caching"() {
        given:
        def builder = cacheProfileBuilder(false, 'kite-cache')

        when:
        def first = builder.build()

        then:
        first.mechanism() == CacheMechanism.AUTOMATIC
    }

    def "a spent builder refuses a second build"() {
        given:
        def builder = spentBuilder(cacheProfileBuilder(false, 'kite-cache'))

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }
}
