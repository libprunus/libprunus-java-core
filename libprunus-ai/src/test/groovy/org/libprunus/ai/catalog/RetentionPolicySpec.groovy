package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.retentionBuilder
import static org.libprunus.ai.catalog.fixture.CatalogTestData.retentionPolicyBuilder
import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder

import spock.lang.Specification

class RetentionPolicySpec extends Specification {
    def "building a retention policy retains its prompt cache bounds"() {
        given:
        def bounds = retentionBuilder().build()
        def builder = retentionPolicyBuilder([(RetentionMechanism.PROMPT_CACHE): bounds])

        when:
        def first = builder.build()

        then:
        first.mechanisms() == [(RetentionMechanism.PROMPT_CACHE): bounds]
    }

    def "a spent builder refuses a second build"() {
        given:
        def bounds = retentionBuilder().build()
        def builder = spentBuilder(retentionPolicyBuilder([(RetentionMechanism.PROMPT_CACHE): bounds]))

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }
}
